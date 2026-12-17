package de.komoot.photon.api;

import de.komoot.photon.App;
import de.komoot.photon.PhotonDoc;
import de.komoot.photon.nominatim.model.AddressType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Date;

import static net.javacrumbs.jsonunit.assertj.JsonAssertions.assertThatJson;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class ApiLookupTest extends ApiBaseTester {

    @BeforeAll
    void setUp(@TempDir Path dataDirectory) throws Exception {
        getProperties().setImportDate(new Date());
        setUpES(dataDirectory);

        setupDocs(
                new PhotonDoc()
                        .placeId("1000").osmType("N").osmId(1).tagKey("place").tagValue("city")
                        .importance(0.6).addressType(AddressType.CITY)
                        .centroid(makePoint(13.38886, 52.51704))
                        .names(makeDocNames("name", "berlin")),
                new PhotonDoc()
                        .placeId("1001").osmType("W").osmId(1).tagKey("highway").tagValue("residential")
                        .importance(0.3).addressType(AddressType.STREET)
                        .centroid(makePoint(13.39026, 52.54714))
                        .names(makeDocNames("name", "wayside")),
                new PhotonDoc()
                        .placeId("1002").osmType("R").osmId(3).tagKey("boundary").tagValue("administrative")
                        .importance(0.3).addressType(AddressType.DISTRICT)
                        .centroid(makePoint(13.4, 52.5))
                        .names(makeDocNames("name", "mitte")),
                // Two documents for the same OSM object.
                new PhotonDoc()
                        .placeId("1003").osmType("W").osmId(4).tagKey("building").tagValue("yes")
                        .importance(0.1).addressType(AddressType.HOUSE)
                        .centroid(makePoint(13.41, 52.51))
                        .houseNumber("1"),
                new PhotonDoc()
                        .placeId("1004").osmType("W").osmId(4).tagKey("building").tagValue("yes")
                        .importance(0.1).addressType(AddressType.HOUSE)
                        .centroid(makePoint(13.41, 52.51))
                        .houseNumber("3")
        );

        startAPI();
    }

    @AfterAll
    @Override
    public void tearDown() {
        App.shutdown();
        shutdownES();
    }

    @Test
    void testSingleLookup() throws IOException {
        assertThatJson(readURL("/lookup?ids=N1")).isObject()
                .node("features").isArray().hasSize(1)
                .element(0).isObject()
                .node("properties").isObject()
                .containsEntry("osm_type", "N")
                .containsEntry("osm_id", 1)
                .containsEntry("name", "berlin");
    }

    @Test
    void testTypeIsDistinguished() throws IOException {
        assertThatJson(readURL("/lookup?ids=W1")).isObject()
                .node("features").isArray().hasSize(1)
                .element(0).isObject()
                .node("properties").isObject()
                .containsEntry("osm_type", "W")
                .containsEntry("name", "wayside");
    }

    @Test
    void testResultsInRequestOrder() throws IOException {
        var json = readURL("/lookup?ids=r3,N1,W1");
        assertThatJson(json).node("features").isArray().hasSize(3);
        assertThatJson(json).node("features[0].properties.osm_type").isEqualTo("R");
        assertThatJson(json).node("features[1].properties.osm_type").isEqualTo("N");
        assertThatJson(json).node("features[2].properties.osm_type").isEqualTo("W");
    }

    @Test
    void testMultipleDocsForOneObject() throws IOException {
        assertThatJson(readURL("/lookup?ids=W4")).isObject()
                .node("features").isArray().hasSize(2);
    }

    @Test
    void testUnknownId() throws IOException {
        assertThatJson(readURL("/lookup?ids=N999")).isObject()
                .node("features").isArray().isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/lookup", "/lookup?ids=", "/lookup?ids=X1", "/lookup?ids=N", "/lookup?ids=Nabc",
            "/lookup?ids=N1&q=berlin", "/lookup?ids=N1&limit=3"})
    void testBadRequest(String url) {
        assertHttpResponseCode(url, 400);
    }
}
