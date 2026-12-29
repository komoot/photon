package de.komoot.photon.nominatim;

import de.komoot.photon.*;
import de.komoot.photon.config.PostgresqlConfig;
import de.komoot.photon.nominatim.model.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.locationtech.jts.geom.Geometry;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;

import java.util.*;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Importer for updates from a Nominatim database.
 */
@NullMarked
public class NominatimUpdater extends NominatimConnector {
    private static final Logger LOGGER = LogManager.getLogger();

    private static final String TRIGGER_SQL = """
            DROP TABLE IF EXISTS photon_updates;
            CREATE TABLE photon_updates (rel TEXT, place_id BIGINT,
                                         operation TEXT,
                                         indexed_date TIMESTAMP WITH TIME ZONE);
            CREATE OR REPLACE FUNCTION photon_update_func()
             RETURNS TRIGGER AS $$
            BEGIN
              INSERT INTO photon_updates(
                 VALUES (TG_TABLE_NAME, OLD.place_id, TG_OP, statement_timestamp()));
              RETURN NEW;
            END; $$ LANGUAGE plpgsql;
            CREATE OR REPLACE TRIGGER photon_trigger_update_placex
               AFTER UPDATE ON placex FOR EACH ROW
               WHEN (OLD.indexed_status > 0 AND NEW.indexed_status = 0)
               EXECUTE FUNCTION photon_update_func();
            CREATE OR REPLACE TRIGGER photon_trigger_delete_placex
               AFTER DELETE ON placex FOR EACH ROW
               EXECUTE FUNCTION photon_update_func();
            CREATE OR REPLACE TRIGGER photon_trigger_update_interpolation
               AFTER UPDATE ON location_property_osmline FOR EACH ROW
               WHEN (OLD.indexed_status > 0 AND NEW.indexed_status = 0)
               EXECUTE FUNCTION photon_update_func();
            CREATE OR REPLACE TRIGGER photon_trigger_delete_interpolation
               AFTER DELETE ON location_property_osmline FOR EACH ROW
               EXECUTE FUNCTION photon_update_func()
            """;
    private static final String TRIGGER_SQL_POSTCODE = """
            CREATE OR REPLACE TRIGGER photon_trigger_update_postcode
               AFTER UPDATE ON %s FOR EACH ROW
               WHEN (OLD.indexed_status > 0 AND NEW.indexed_status = 0)
               EXECUTE FUNCTION photon_update_func();
            CREATE OR REPLACE TRIGGER photon_trigger_delete_postcode
               AFTER DELETE ON %s FOR EACH ROW
               EXECUTE FUNCTION photon_update_func()
            """;

    static class ChangeCounter {
        int updated = 0;
        int deleted = 0;

        void logState(String objectType) {
            LOGGER.info("{} {} created or updated, {} deleted", updated, objectType, deleted);
        }
    }

    @Nullable private Updater updater;

    /**
     * Map a row from location_property_osmline (address interpolation lines) to a photon doc.
     */
    private final RowMapper<@Nullable Iterable<PhotonDoc>> osmlineToNominatimResult;
    /**
     * Maps a placex row in nominatim to a photon doc.
     * Some attributes are still missing and can be derived by connected address items.
     */
    private final RowMapper<Iterable<PhotonDoc>> placeToNominatimResult;

    /**
     * Lock to prevent thread from updating concurrently.
     */
    private final ReentrantLock updateLock = new ReentrantLock();

    @Nullable private PlaceRowMapper placeRowMapper;
    private final String osmlineBaseSQL;
    private final NominatimAddressCache addressCache;

    public NominatimUpdater(PostgresqlConfig config, DatabaseProperties dbProperties) {
        this(config, new PostgisDataAdapter(), dbProperties);
    }

    public NominatimUpdater(PostgresqlConfig config, DBDataAdapter dataAdapter, DatabaseProperties dbProperties) {
        super(config, dataAdapter, dbProperties);

        addressCache = new NominatimAddressCache(dataAdapter, dbProperties.getLanguages());

        placeToNominatimResult = (rs, rowNum) -> {
            final PhotonDoc doc = getPlaceRowMapper().mapRow(rs, rowNum);

            if (rs.getInt("rank_search") == 30 && rs.getString("parent_class") != null) {
                doc.addAddresses(List.of(AddressRow.make(
                        dbutils.getMap(rs, "parent_name"),
                        rs.getString("parent_class"),
                        rs.getString("parent_type"),
                        AddressType.fromRank(rs.getInt("parent_rank_address")),
                        dbProperties.getLanguages())));
            }
            doc.addAddresses(
                    addressCache.getOrLoadAddressList(template, rs.getString("addresslines")));

            // Add address last, so it takes precedence.
            final var address = dbutils.getMap(rs, "address");
            doc.addAddresses(address, dbProperties.getLanguages());
            doc.postcode(rs.getString("postcode")); // ignore all other sources of postcode

            assert countryNames != null;
            doc.setCountry(countryNames.get(rs.getString("country_code")));

            return new PhotonDocAddressSet(doc, address, includeUnnamed);
        };

        // Setup handling of interpolation table.
        final var osmlineRowMapper = new OsmlineRowMapper();
        osmlineBaseSQL = osmlineRowMapper.makeBaseQuery(dataAdapter);
        osmlineToNominatimResult = (rs, rownum) -> {
            PhotonDoc doc = osmlineRowMapper.mapRow(rs, rownum);

            if (rs.getString("parent_class") != null) {
                doc.addAddresses(List.of(AddressRow.make(
                        dbutils.getMap(rs, "parent_name"),
                        rs.getString("parent_class"),
                        rs.getString("parent_type"),
                        AddressType.fromRank(rs.getInt("parent_rank_address")),
                        dbProperties.getLanguages())));
            }
            doc.addAddresses(
                    addressCache.getOrLoadAddressList(template, rs.getString("addresslines")));
            doc.addAddresses(dbutils.getMap(rs, "address"), dbProperties.getLanguages());
            doc.postcode(rs.getString("postcode")); // ignore all other sources of postcode
            assert countryNames != null;
            doc.setCountry(countryNames.get(rs.getString("country_code")));

            Geometry geometry = dbutils.extractGeometry(rs, "linegeo");

            if (geometry == null) {
                return null;
            }

            return new PhotonDocInterpolationSet(
                    doc, rs.getLong("startnumber"), rs.getLong("endnumber"),
                    rs.getLong("step"), geometry);
        };
    }

    public boolean isBusy() {
        return updateLock.isLocked();
    }

    public boolean isSetUpForUpdates() {
        Integer result = template.queryForObject("SELECT count(*) FROM pg_tables WHERE tablename = 'photon_updates'", Integer.class);
        return (result != null) && (result > 0);
    }

    public void setUpdater(Updater updater) {
        this.updater = updater;
    }

    public void initUpdates(String updateUser) {
        LOGGER.info("Creating tracking tables");
        String postcodeTable = hasPostcodeTablesWithGeometry() ? "location_postcodes" : "location_postcode";
        txTemplate.executeWithoutResult((t) -> {
                template.execute(TRIGGER_SQL);
                template.execute(String.format(TRIGGER_SQL_POSTCODE, postcodeTable, postcodeTable));
                template.execute("GRANT SELECT, DELETE ON photon_updates TO \"" + updateUser + '"');
        });
    }

    public void update() {
        assert updater != null;

        if (updateLock.tryLock()) {
            try {
                loadCountryNames(dbProperties.getLanguages());
                updateFromPlacex();
                updateFromInterpolations();
                updateFromPostcodes();
            } finally {
                try {
                    updater.finish();
                    LOGGER.info("Finished updating");
                } finally {
                    updateLock.unlock();
                }
            }
        } else {
            LOGGER.info("Update already in progress");
        }
    }

    private void updateFromPlacex() {
        assert updater != null;

        LOGGER.info("Starting place updates");
        final var changes = new ChangeCounter();

        for (UpdateRow place : getPlaces("placex")) {
            long placeId = place.placeId();

            if (place.toDelete()) {
                changes.deleted++;
                updater.delete(Long.toString(placeId));
            } else {
                updater.addOrUpdate(getByPlaceId(placeId));
                changes.updated++;
            }

        }

        changes.logState("places");
    }

    /**
     * Update documents generated from address interpolations.
     */
    private void updateFromInterpolations() {
        // .isUsefulForIndex() should always return true for documents
        // created from interpolations so no need to check them
        assert updater != null;
        LOGGER.info("Starting interpolations");
        final var changes = new ChangeCounter();

        for (UpdateRow place : getPlaces("location_property_osmline")) {
            long placeId = place.placeId();

            if (place.toDelete()) {
                changes.deleted++;
                updater.delete(Long.toString(placeId));
            } else {
                updater.addOrUpdate(getInterpolationsByPlaceId(placeId));
                changes.updated++;
            }

        }

        changes.logState("interpolations");
    }

    private void updateFromPostcodes() {
        NominatimTableAccessor postcodeMapper;
        String tableName;
        if (hasPostcodeTablesWithGeometry()) {
            postcodeMapper = new PostcodeRowMapper(dbutils, dbProperties.getSupportGeometries());
            tableName = "location_postcodes";
        } else {
            postcodeMapper = new PostcodeOldStyleRowMapper(dbutils);
            tableName = "location_postcode";
        }
        assert updater != null;
        LOGGER.info("Starting postcodes");
        final var changes = new ChangeCounter();

        for (UpdateRow place : getPlaces(tableName)) {
            long placeId = place.placeId();

            if (place.toDelete()) {
                changes.deleted++;
                updater.delete(Long.toString(placeId));
            } else {
                template.query(
                        postcodeMapper.makeBaseQuery("p.place_id = ? and p.indexed_status = 0"),
                        rs -> {
                            var doc = postcodeMapper.rowToDoc(rs);

                            if (rs.getString("parent_class") != null) {
                                doc.addAddresses(List.of(AddressRow.make(
                                        dbutils.getMap(rs, "parent_name"),
                                        rs.getString("parent_class"),
                                        rs.getString("parent_type"),
                                        AddressType.fromRank(rs.getInt("parent_rank_address")),
                                        dbProperties.getLanguages())));
                            }

                            doc.addAddresses(
                                    addressCache.getOrLoadAddressList(template, rs.getString("addresslines")));
                            assert countryNames != null;
                            doc.setCountry(countryNames.get(rs.getString("country_code")));

                            updater.addOrUpdate(List.of(doc));
                            changes.updated++;
                        }, placeId);
            }

        }

        changes.logState("postcodes");
    }

    private List<UpdateRow> getPlaces(String table) {
        return txTemplate.execute(new TransactionCallback<>() {
            @Override
            @NonNull
            public List<UpdateRow> doInTransaction(TransactionStatus status) {
                List<UpdateRow> results = template.query(dbutils.deleteReturning(
                                "DELETE FROM photon_updates WHERE rel = ?", "place_id, operation, indexed_date"),
                        (rs, rowNum) -> {
                            boolean isDelete = "DELETE".equals(rs.getString("operation"));
                            return new UpdateRow(rs.getLong("place_id"), isDelete, rs.getTimestamp("indexed_date"));
                        }, table);

                // For each place only keep the newest item.
                // Order doesn't really matter because updates of each place are independent now.
                results.sort(Comparator.comparing(UpdateRow::placeId).thenComparing(
                        Comparator.comparing(UpdateRow::updateDate).reversed()));

                ArrayList<UpdateRow> todo = new ArrayList<>();
                long prevId = -1;
                for (UpdateRow row : results) {
                    if (row.placeId() != prevId) {
                        prevId = row.placeId();
                        todo.add(row);
                    }
                }

                return todo;
            }
        });
    }

    public Iterable<PhotonDoc> getByPlaceId(long placeId) {
        var result = template.query(
                getPlaceRowMapper().makeBaseSelect() +
                        "     , parent.class as parent_class, parent.type as parent_type," +
                        "       parent.rank_address as parent_rank_address, parent.name as parent_name" +
                        " FROM placex p LEFT JOIN placex parent ON p.parent_place_id = parent.place_id" +
                        " WHERE p.place_id = ? and p.indexed_status = 0",
                placeToNominatimResult, placeId);

        return result.isEmpty() ? List.of() : result.getFirst();
    }

    private PlaceRowMapper getPlaceRowMapper() {
        if (placeRowMapper == null) {
            placeRowMapper = new PlaceRowMapper(dbutils, dbProperties.getLanguages(),
                    dbProperties.getSupportGeometries(), hasCategoriesColumn());
        }
        return placeRowMapper;
    }

    public Iterable<PhotonDoc> getInterpolationsByPlaceId(long placeId) {
        var result = template.query(
                osmlineBaseSQL + " AND p.place_id = ? and p.indexed_status = 0",
                osmlineToNominatimResult, placeId);

        return (result.isEmpty() || result.getFirst() == null) ? List.of() : result.getFirst();
    }

}
