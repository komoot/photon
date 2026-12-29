package de.komoot.photon.json;

import de.komoot.photon.ConfigExtraTags;
import de.komoot.photon.Importer;
import de.komoot.photon.PhotonDoc;
import de.komoot.photon.UsageException;
import de.komoot.photon.nominatim.model.AddressRow;
import de.komoot.photon.nominatim.model.NameMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.File;
import java.io.InputStream;
import java.util.*;

@NullMarked
public class JsonReader {
    private static final Logger LOGGER = LogManager.getLogger();

    private final JsonParser parser;
    @Nullable private NominatimDumpHeader header = null;
    private final Map<String, NameMap> countryNames = new HashMap<>();
    private final Map<String, AddressRow> addressCache = new HashMap<>();

    private boolean useFullGeometries = false;
    private ConfigExtraTags extraTags = new ConfigExtraTags();
    private String @Nullable [] countryFilter = null;
    private Set<String> languages = Set.of();

    public JsonReader(File inputFile) {
        parser = configureObjectMapper().createParser(inputFile);
        parser.nextToken();
    }

    public JsonReader(InputStream inputStream) {
        parser = configureObjectMapper().createParser(inputStream);
        parser.nextToken();
    }

    private JsonMapper configureObjectMapper() {
        return JsonMapper.builder()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                .configure(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES, true)
                .build();
    }

    public void setUseFullGeometries(boolean enable) {
        useFullGeometries = enable;
    }

    public void setExtraTags(ConfigExtraTags extraTags) {
        this.extraTags = extraTags;
    }

    public void setCountryFilter(String @Nullable [] countries) {
        if (countries == null || countries.length == 0) {
            this.countryFilter = null;
        } else {
            this.countryFilter = Arrays.stream(countries).map(String::toUpperCase).toArray(String[]::new);
            Arrays.sort(this.countryFilter);
        }
    }

    public void setLanguages(Set<String> languages) {
        this.languages = languages;
    }

    public void readHeader() {
        final String docType = readStartDocument();

        if (!NominatimDumpHeader.DOCUMENT_TYPE.equals(docType)) {
            LOGGER.error("Expected header document, got '{}' at {}", docType, parser.currentLocation());
            throw new UsageException("Invalid dump file.");
        }

        header = parser.readValueAs(NominatimDumpHeader.class);

        readEndDocument();
    }

    @Nullable
    public Date getImportDate() {
        if (header == null) {
            throw new RuntimeException("Import date is only available after reading the file header.");
        }

        return header.getDataTimestamp();
    }

    public void readFile(Importer importThread, boolean includeUnnamed) {
        String docType = readStartDocument();
        String currentCountry = "NONE";
        boolean isSortedByCountry = header != null && header.isSortedByCountry();
        boolean hasAddressLines = header == null || header.hasAddressLines();
        while (docType != null) {
            if (NominatimPlaceDocument.DOCUMENT_TYPE.equals(docType)) {
                NominatimPlaceDocument parseDoc = null;
                Iterable<PhotonDoc> docs;
                if (parser.isExpectedStartObjectToken()) {
                    parseDoc = parsePlaceDocument();
                    docs = parseDoc.asMultiAddressDocs(countryFilter, languages, includeUnnamed);
                } else if (parser.isExpectedStartArrayToken()) {
                    List<PhotonDoc> docList = new ArrayList<>();
                    while (parser.nextToken() != JsonToken.END_ARRAY) {
                        parseDoc = parsePlaceDocument();
                        final var doc = parseDoc.asSimpleDoc(languages);
                        if ((includeUnnamed || doc.isUsefulForIndex())
                                && (countryFilter == null
                                    || (doc.getCountryCode() != null
                                        && Arrays.binarySearch(countryFilter, doc.getCountryCode()) >= 0))) {
                            docList.add(doc);
                        }
                    }
                    docs = docList;
                } else {
                    LOGGER.error("Place document must contain object or an array of objects at {}", parser.currentLocation());
                    throw new UsageException("Invalid json file.");
                }

                if (parseDoc != null) {
                    String cc = parseDoc.getCountryCode();
                    if (isSortedByCountry && cc != null && !currentCountry.equals(cc)) {
                        addressCache.clear();
                        currentCountry = cc;
                    }
                    if (hasAddressLines && parseDoc.getPlaceId() != null) {
                        var row = parseDoc.asAddressRow(languages);
                        if (row != null) {
                            addressCache.put(parseDoc.getPlaceId(), row);
                        }
                    }
                }

                var it = docs.iterator();
                if (it.hasNext()) {
                    while (it.hasNext()) {
                        var doc = it.next();
                        if (doc.getCountryCode() != null) {
                            var names = countryNames.get(doc.getCountryCode());
                            if (names != null) {
                                doc.setCountry(names);
                            }
                        }

                    }

                    importThread.add(docs);
                }
            } else if (CountryInfo.DOCUMENT_TYPE.equals(docType)) {
                if (!parser.isExpectedStartArrayToken()) {
                    LOGGER.error("CountryInfo document must contain an array of objects at {}", parser.currentLocation());
                    throw new UsageException("Invalid json file.");
                }
                while (parser.nextToken() != JsonToken.END_ARRAY) {
                    var cinfo = parser.readValueAs(CountryInfo.class);
                    countryNames.put(cinfo.getCountryCode().toUpperCase(),
                                     NameMap.makeForPlace(cinfo.getName(), languages));
                }
            } else {
                LOGGER.warn("Unknown document type '{}'. Ignored.", docType);
                parser.skipChildren();
            }

            readEndDocument();
            docType = readStartDocument();
        }
    }

    private NominatimPlaceDocument parsePlaceDocument() {
        final var doc = parser.readValueAs(NominatimPlaceDocument.class);


        if (!useFullGeometries) {
            doc.disableGeometries();
        }

        doc.filterExtraTags(extraTags);

        doc.completeAddressLines(addressCache);
        return doc;
    }

    @Nullable
    private String readStartDocument() {
        if (!parser.hasCurrentToken()) {
            return null;
        }

        if (!parser.isExpectedStartObjectToken()) {
            LOGGER.error("Invalid document start. Got token {} at {}", parser.currentToken(), parser.currentLocation());
            throw new UsageException("Invalid dump file.");
        }

        final String fieldName = parser.nextName();
        if (!DumpFields.DOCUMENT_TYPE.equals(fieldName)) {
            LOGGER.error("Unexpected field '{}' instead of '{}' at {}",
                    fieldName, DumpFields.DOCUMENT_TYPE, parser.currentLocation());
            throw new UsageException("Invalid dump file.");
        }

        final String documentType = parser.nextStringValue();

        while (parser.nextToken() != JsonToken.END_OBJECT) {
            if (DumpFields.DOCUMENT_CONTENT.equals(parser.currentName())) {
                parser.nextToken();
                return documentType;
            } else {
                // ignore any extra information
                parser.nextToken();
                parser.skipChildren().nextToken();
            }
        }

        LOGGER.error("Missing '{}' field at {}",
                DumpFields.DOCUMENT_CONTENT, parser.currentLocation());
        throw new UsageException("Invalid dump file.");
    }

    private void readEndDocument() {
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            if (!parser.isExpectedStartObjectToken()) {
                LOGGER.error("Unexpected token while reading end of document at {}", parser.currentLocation());
                throw new UsageException("Invalid dump file.");
            }

            // ignore any extra information
            parser.skipChildren().nextToken();
        }
        parser.nextToken();
    }
}
