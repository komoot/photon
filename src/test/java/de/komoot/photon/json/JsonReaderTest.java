package de.komoot.photon.json;

import de.komoot.photon.ConfigExtraTags;
import de.komoot.photon.UsageException;
import de.komoot.photon.nominatim.model.AddressType;
import de.komoot.photon.nominatim.testdb.CollectingImporter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.GeometryFactory;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.*;

class JsonReaderTest {
    private final GeometryFactory geomFactory = new GeometryFactory();
    private final StringWriter inBuffer = new StringWriter();
    private final PrintWriter input = new PrintWriter(inBuffer);

    private ConfigExtraTags configExtraTags = new ConfigExtraTags();
    private String[] configCountries = null;
    private boolean configGeometryColumn = false;
    private boolean configIncludeUnnamed = false;

    private static final String TEST_SIMPLE_CONTENT = """
            {"place_id":100818,"object_type":"W","object_id":223306798,"categories" : ["osm.waterway.stream"], "rank_address" : 0, "rank_search" : 22, "importance" : 0.10667666666666664,"name":{"name": "Spiersbach", "name:de": "Spiersbach", "alt_name": "Spirsbach"},"extra":{"boat": "no"},"country_code":"at","centroid":[9.53713454,47.27052526],"geometry":{"type":"LineString","coordinates":[[9.5461636,47.2415541],[9.5558108,47.2955234],[9.556083,47.2962812],[9.554958,47.2966235]]}}""";
    private static final String TEST_SIMPLE_STREAM =
            "{\"type\":\"Place\",\"content\":" + TEST_SIMPLE_CONTENT + "}";
    private static final String TEST_SIMPLE_ARRAY_STREAM =
            "{\"type\":\"Place\",\"content\": [" + TEST_SIMPLE_CONTENT + "]}";

    private InputStream inBufferAsStream() {
        return new ByteArrayInputStream(inBuffer.getBuffer().toString().getBytes(StandardCharsets.UTF_8));
    }

    private CollectingImporter readJson() throws IOException {
        var importer = new CollectingImporter();

        try {
            var reader = new JsonReader(inBufferAsStream());
            if (configCountries != null) {
                reader.setCountryFilter(configCountries);
            }
            reader.setExtraTags(configExtraTags);
            reader.setUseFullGeometries(configGeometryColumn);
            reader.setCountryFilter(configCountries);
            reader.setLanguages(Set.of("en", "de"));

            reader.readFile(importer, configIncludeUnnamed);
        } finally {
            importer.finish();
        }

        assertThat(importer.getFinishCalled()).isEqualTo(1);

        return importer;
    }

    @Test
    void testSimpleImportDefault() throws IOException {
        input.println(TEST_SIMPLE_STREAM);
        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("placeId", "100818")
                .hasFieldOrPropertyWithValue("osmType", "W")
                .hasFieldOrPropertyWithValue("osmId", 223306798L)
                .hasFieldOrPropertyWithValue("tagKey", "waterway")
                .hasFieldOrPropertyWithValue("tagValue", "stream")
                .hasFieldOrPropertyWithValue("name", Map.of("default", "Spiersbach", "de", "Spiersbach", "alt", "Spirsbach"))
                .hasFieldOrPropertyWithValue("postcode", null)
                .hasFieldOrPropertyWithValue("extratags", Map.of())
                .hasFieldOrPropertyWithValue("bbox", new Envelope(9.5461636, 9.556083, 47.2415541, 47.2966235))
                .hasFieldOrPropertyWithValue("importance", 0.10667666666666664)
                .hasFieldOrPropertyWithValue("countryCode", "AT")
                .hasFieldOrPropertyWithValue("addressType", AddressType.OTHER)
                .hasFieldOrPropertyWithValue("houseNumber", null)
                .hasFieldOrPropertyWithValue("centroid", geomFactory.createPoint(new Coordinate(9.53713454, 47.27052526)))
                .hasFieldOrPropertyWithValue("geometry", null);
    }

    @Test
    void testImportDocumentAsArray() throws IOException {
        input.write("{\"type\":\"Place\",\"content\": [");
        input.write(TEST_SIMPLE_CONTENT);
        input.write(",");
        input.write(TEST_SIMPLE_CONTENT.replaceFirst("223306798", "223306799"));
        input.write("]}");

        var importer = readJson();

        assertThat(importer)
                .hasSize(2)
                .allSatisfy(d -> assertThat(d)
                        .hasFieldOrPropertyWithValue("placeId", "100818")
                        .hasFieldOrPropertyWithValue("osmType", "W")
                        .hasFieldOrPropertyWithValue("tagKey", "waterway")
                        .hasFieldOrPropertyWithValue("tagValue", "stream")
                        .hasFieldOrPropertyWithValue("name", Map.of("default", "Spiersbach", "de", "Spiersbach", "alt", "Spirsbach"))
                        .hasFieldOrPropertyWithValue("postcode", null)
                        .hasFieldOrPropertyWithValue("extratags", Map.of())
                        .hasFieldOrPropertyWithValue("bbox", new Envelope(9.5461636, 9.556083, 47.2415541, 47.2966235))
                        .hasFieldOrPropertyWithValue("importance", 0.10667666666666664)
                        .hasFieldOrPropertyWithValue("countryCode", "AT")
                        .hasFieldOrPropertyWithValue("addressType", AddressType.OTHER)
                        .hasFieldOrPropertyWithValue("houseNumber", null)
                        .hasFieldOrPropertyWithValue("addressParts", Map.of())
                        .hasFieldOrPropertyWithValue("centroid", geomFactory.createPoint(new Coordinate(9.53713454, 47.27052526)))
                        .hasFieldOrPropertyWithValue("geometry", null))
                .extracting("osmId")
                .containsExactly(223306798L, 223306799L);
    }

    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testPlaceIDAsString(String doc) throws IOException {
        input.println(doc.replaceFirst("100818", "\"X45D4\""));

        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("placeId", "X45D4");
    }

    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testPlaceIDTooLong(String doc) {
        input.println(doc.replaceFirst("100818", "1".repeat(61)));

        assertThatRuntimeException()
                .isThrownBy(this::readJson)
                .withMessageContaining("exceed 60 char");
    }

    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testPlaceIDInvalidCharacters(String doc) {
        input.println(doc.replaceFirst("100818", "\"a b@\""));

        assertThatRuntimeException()
                .isThrownBy(this::readJson)
                .withMessageContaining("must only consist of letters");
    }

    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testSimpleImportWithGeometry(String doc) throws IOException {
        configGeometryColumn = true;
        input.println(doc);
        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("placeId", "100818")
                .hasFieldOrPropertyWithValue("bbox", new Envelope(9.5461636, 9.556083, 47.2415541, 47.2966235))
                .hasFieldOrPropertyWithValue("centroid", geomFactory.createPoint(new Coordinate(9.53713454, 47.27052526)))
                .hasFieldOrPropertyWithValue("geometry", geomFactory.createLineString(new Coordinate[]{
                        new Coordinate(9.5461636, 47.2415541),
                        new Coordinate(9.5558108, 47.2955234),
                        new Coordinate(9.556083, 47.2962812),
                        new Coordinate(9.554958, 47.2966235)
                }));

    }

    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testImportWithCountryInfo(String doc) throws IOException {
        input.println("""
                {"type":"CountryInfo","content":[{"country_code":"at","name":{"name": "Österreich", "name:ab": "Австриа", "name:de": "Österreich", "name:dv": "އޮސްޓްރިއާ", "name:dz": "ཨས་ཊི་ཡ", "name:ee": "Austria", "name:el": "Αυστρία", "name:en": "Austria"}}]}""");
        input.println(doc);
        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("addressParts", Map.of(
                        AddressType.COUNTRY, Map.of("de", "Österreich", "default", "Österreich", "en", "Austria")
                ));
    }

    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testSimpleImportAllExtraTags(String doc) throws IOException {
        configExtraTags = new ConfigExtraTags(List.of("ALL"));
        input.println(doc);
        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("placeId", "100818")
                .hasFieldOrPropertyWithValue("extratags", Map.of("boat", "no"));
    }

    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testSimpleImportSomeExtraTagsPositive(String doc) throws IOException {
        configExtraTags = new ConfigExtraTags(List.of("maxspeed", "boat"));
        input.println(doc);
        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("placeId", "100818")
                .hasFieldOrPropertyWithValue("extratags", Map.of("boat", "no"));
    }

    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testSimpleImportSomeExtraTagsNegative(String doc) throws IOException {
        configExtraTags = new ConfigExtraTags(List.of("maxspeed", "surface"));
        input.println(doc);
        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("placeId", "100818")
                .hasFieldOrPropertyWithValue("extratags", Map.of());
    }

    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testSimpleImportCoutrylessPlace(String doc) throws IOException {
        input.println(doc.replaceAll(",\"country_code\":\"at\"", ""));
        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("countryCode", null);
    }

    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testSimpleImportCountryFilterPositive(String doc) throws IOException {
        configCountries = new String[]{"de", "li"};
        input.println(doc);
        var importer = readJson();

        assertThat(importer.size()).isEqualTo(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testSimpleImportCountryFilterAgainstCoutrylessPlace(String doc) throws IOException {
        configCountries = new String[]{"de", "li"};
        input.println(doc.replaceAll(",\"country_code\":\"at\"", ""));
        var importer = readJson();

        assertThat(importer.size()).isEqualTo(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testSimpleImportCountryFilterNegative(String doc) throws IOException {
        configCountries = new String[]{"at", "li"};
        input.println(doc);
        var importer = readJson();

        assertThat(importer.size()).isEqualTo(1);
    }

    @Test
    void testIncludeUnnamedPlaces() throws IOException {
        configCountries = new String[]{"de"};
        input.println("""
                {"type":"Place","content":{"place_id":1,"country_code":"de","categories":["osm.leisure.park"]}}
                {"type":"Place","content":[{"place_id":2,"country_code":"de","categories":["osm.amenity.bench"]}]}
                {"type":"Place","content":{"place_id":3,"country_code":"at","categories":["osm.leisure.park"]}}
                {"type":"Place","content":[{"place_id":4,"country_code":"at","categories":["osm.amenity.bench"]}]}
                """);

        assertThat(readJson()).isEmpty();

        configIncludeUnnamed = true;
        assertThat(readJson()).extracting("placeId").containsExactly("1", "2");
    }

    @Test
    void testAddressFromAddressLines() throws IOException {
        input.println("""
                {"type":"Place","content":{"place_id" : 105903, "object_type" : "R", "object_id" : 1155956, "categories" : ["osm.place.city"], "rank_address" : 16, "rank_search" : 16, "importance" : 0.6014034960585685,"admin_level":8,"name":{"name": "Vaduz", "name:de": "VaduzD", "name:it": "VaduzI"},"centroid":[9.52279620,47.13928620],"geometry":{"type":"Point","coordinates":[9.4950763,47.1569405]}}}""");
        input.println("""
                {"type":"Place","content":{"place_id" : 105764, "object_type" : "N", "object_id" : 4637485890, "categories" : ["osm.amenity.theatre"], "rank_address" : 30, "rank_search" : 30, "importance" : 9.99999999995449e-06,"parent_place_id":106180,"name":{"name": "Kleintheater Schlösslekeller"},"address":{"country": "LI", "postcode": "9490"},"postcode":"9490","country_code":"li","addresslines":[{"place_id":"106180","rank_address":26,"isaddress":true},{"place_id":105903,"rank_address":16,"isaddress":true}, {"place_id":106289,"rank_address":12,"isaddress":true}],"centroid":[9.52394930,47.12904370],"geometry":{"type":"Point","coordinates":[9.5239493,47.1290437]}}}""");

        var importer = readJson();

        assertThat(importer)
                .hasSize(2)
                .last()
                .hasFieldOrPropertyWithValue("placeId", "105764")
                .hasFieldOrPropertyWithValue("postcode", "9490")
                .hasFieldOrPropertyWithValue("addressParts",
                        Map.of(AddressType.CITY,
                                Map.of("default", "Vaduz", "de", "VaduzD")));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            """
            {"city": "Vaduz", "city:de": "VaduzD", "city:hu": "VaduzHU", "other1": "This", "other2": "That", "other1:de": "Dies", "other2:de": "Das", "other3": null}""",
            """
            {"city": "Vaduz", "city:de": "VaduzD", "city:hu": "VaduzHU", "other": ["This", "That"], "other:de": ["Dies", "Das", 1, null, {}], "other:hu": {"name": "foo"}}""",
            """
            {"city": ["Vaduz", "This", "That"], "city:de": ["VaduzD", "Dies", "Das"], "city:hu": "VaduzHU"}"""
    })
    void testAddressFromAddressField(String addressString) throws IOException {
        input.println("""
                {"type":"Place","content":{"place_id" : 105764, "object_type" : "N", "object_id" : 4637485890, "categories" : ["osm.amenity.theatre"], "rank_address" : 30, "rank_search" : 30, "importance" : 9.99999999995449e-06,"parent_place_id":106180,"name":{"name": "Kleintheater Schlösslekeller"},"address":"""
                + addressString + """
                ,"postcode":"9490","country_code":"li","addresslines":[{"place_id":106180,"rank_address":26,"isaddress":true},{"place_id":105903,"rank_address":16,"isaddress":true}, {"place_id":106289,"rank_address":12,"isaddress":true}],"centroid":[9.52394930,47.12904370]}}""");

        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("addressParts", Map.of(
                        AddressType.CITY, Map.of("default", "Vaduz", "de", "VaduzD")))
                .hasFieldOrPropertyWithValue("context", Map.of(
                        "default", Set.of("This", "That"),
                        "de", Set.of("Dies", "Das")));

    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "{}", "[]", "\"A String\"", "34",
            "{\"content\": {}}",
            "{\"type\": \"NominatimDumpFile\"}",
            "{\"type\":\"CountryInfo\", \"content\":{}}"})
    void testInvalidHeader(String content) throws IOException {
        inBuffer.append(content);
        var reader = new JsonReader(inBufferAsStream());

        assertThatExceptionOfType(UsageException.class)
                .isThrownBy(reader::readHeader)
                .withMessageContaining("Invalid dump file");
    }

    @Test
    void testGoodHeader() throws IOException {
        inBuffer.append("""
                {"type":"NominatimDumpFile","content":{"version":"0.1.0","generator":"nominatim-5.1.0","database_version":"5.1.0-0","features":{"sorted_by_country":true,"has_addresslines":true},"data_timestamp":"2021-01-06T15:53:42+00:00"}}""");

        var reader = new JsonReader(inBufferAsStream());

        reader.readHeader();

        assertThat(reader.getImportDate()).hasSameTimeAs("2021-01-06T15:53:42+00:00");

    }

    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testNullPlaceIdIgnored(String doc) throws IOException {
        input.println(doc.replace("100818", "null"));
        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("placeId", null);
    }

    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testOmitOsmTypeId(String doc) throws IOException {
        input.println(doc.replace("\"object_type\":\"W\",\"object_id\":223306798,", ""));
        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("osmType", null)
                .hasFieldOrPropertyWithValue("osmId", -1L);
    }

    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testNullCategories(String doc) throws IOException {
        input.println(doc.replace("[\"osm.waterway.stream\"]", "null"));
        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("tagKey", "place")
                .hasFieldOrPropertyWithValue("tagValue", "yes")
                .hasFieldOrPropertyWithValue("categories", Set.of());
    }

    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testNullCategory(String doc) throws IOException {
        input.println(doc.replace("[\"osm.waterway.stream\"]", "[null, \"osm.waterway.stream\"]"));
        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("tagKey", "waterway")
                .hasFieldOrPropertyWithValue("tagValue", "stream")
                .hasFieldOrPropertyWithValue("categories", Set.of("osm.waterway.stream"));
    }

    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testInvalidCategories(String doc) throws IOException {
        input.println(doc.replace("[\"osm.waterway.stream\"]",
                "[\"osm.\", \"foo.bar\", \"foo\", \"34,2\", \"ty.#23\", \"number.3-4\", \"ab.c d\", \"-_-.---_-\"]"));
        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("categories", Set.of("foo.bar", "number.3-4", "-_-.---_-"));
    }

    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testNullRankAddressIgnored(String doc) throws IOException {
        input.println(doc.replace("\"rank_address\" : 0", "\"rank_address\" : null"));
        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("addressType", AddressType.OTHER);
    }

    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testNullImportanceIgnored(String doc) throws IOException {
        input.println(doc.replace("0.10667666666666664", "null"));
        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("importance", 0.0);
    }

    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testNullNamesIgnored(String doc) throws IOException {
        input.println(doc.replace("{\"name\": \"Spiersbach\", \"name:de\": \"Spiersbach\", \"alt_name\": \"Spirsbach\"}", "null,\"housenumber\": \"1\""));
        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("name", Map.of())
                .hasFieldOrPropertyWithValue("houseNumber", "1");
    }

    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testNullInNamesIgnored(String doc) throws IOException {
        input.println(doc.replace("\"Spirsbach\"", "null"));
        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("name", Map.of("default", "Spiersbach", "de", "Spiersbach"));
    }

    @Test
    void testNullAddressIgnored() throws IOException {
        input.println("{\"type\":\"Place\",\"content\":{\"place_id\" : 105764, \"object_type\" : \"N\", \"object_id\" : 4637485890, \"categories\" : [\"osm.amenity.theatre\"], \"rank_address\" : 30, \"rank_search\" : 30, \"importance\" : 9.99999999995449e-06,\"parent_place_id\":106180,\"name\":{\"name\": \"Kleintheater Schlösslekeller\"},\"address\":null,\"postcode\":\"9490\",\"country_code\":\"li\",\"addresslines\":[{\"place_id\":106180,\"rank_address\":26,\"fromarea\":false,\"isaddress\":true},{\"place_id\":105903,\"rank_address\":16,\"isaddress\":true,\"fromarea\":true}, {\"place_id\":106289,\"rank_address\":12,\"isaddress\":true,\"fromarea\":true}],\"centroid\":[9.52394930,47.12904370]}}");
        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("addressParts", Map.of())
                .hasFieldOrPropertyWithValue("context", Map.of());

    }

    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testComplexExtraTags(String doc) throws IOException {
        configExtraTags = new ConfigExtraTags(List.of("ALL"));
        input.println(doc.replace("\"boat\": \"no\"",
                """
                        "number": 56.7,
                        "boolean": true,
                        "array": [1, 2, 3],
                        "object": {"foo": "bar"}
                        """));

        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("extratags", Map.of(
                        "number", 56.7,
                        "boolean", true,
                        "array", List.of(1, 2, 3),
                        "object", Map.of("foo", "bar")
                ));
    }


    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testNullExtraIgnored(String doc) throws IOException {
        configExtraTags = new ConfigExtraTags(List.of("ALL"));
        input.println(doc.replace("{\"boat\": \"no\"}", "null"));

        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("extratags", Map.of());
    }


    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testNullInExtraIgnored(String doc) throws IOException {
        configExtraTags = new ConfigExtraTags(List.of("ALL"));
        input.println(doc.replace("\"boat\": \"no\"", "\"access\": \"yes\", \"foot\": null"));

        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("extratags", Map.of("access", "yes"));
    }

    @Test
    void testCustomKeyValuePreferred() throws IOException {
        input.println("""
                {"type":"Place","content":{"osm_key" : "house", "osm_value" : "public", "categories" : ["osm.amenity.theatre"],"name":{"name": "Kleintheater Schlösslekeller"}}}""");
        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("tagKey", "house")
                .hasFieldOrPropertyWithValue("tagValue", "public");

    }

    @Test
    void testCustomKeyValueAfterCategoriesPreferred() throws IOException {
        input.println("""
                {"type":"Place","content":{"categories" : ["osm.amenity.theatre"],"osm_key" : "house", "osm_value" : "public", "name":{"name": "Kleintheater Schlösslekeller"}}}""");
        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("tagKey", "house")
                .hasFieldOrPropertyWithValue("tagValue", "public");

    }

    @Test
    void testKeyValueFallbackCategories() throws IOException {
        input.println("""
                {"type":"Place","content":{"categories" : ["osm.amenity.theatre"], "name":{"name": "Kleintheater Schlösslekeller"}}}""");
        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("tagKey", "amenity")
                .hasFieldOrPropertyWithValue("tagValue", "theatre");

    }

    @Test
    void testKeyValueNoInformation() throws IOException {
        input.println("""
                {"type":"Place","content":{"name":{"name": "Kleintheater Schlösslekeller"}}}""");
        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("tagKey", "place")
                .hasFieldOrPropertyWithValue("tagValue", "yes");

    }

    @ParameterizedTest
    @ValueSource(strings = {TEST_SIMPLE_STREAM, TEST_SIMPLE_ARRAY_STREAM})
    void testAddressType(String doc) throws IOException {
        input.println(doc.replace("\"rank_address\" : 0", "\"address_type\" : \"house\""));
        var importer = readJson();

        assertThat(importer).singleElement()
                .hasFieldOrPropertyWithValue("addressType", AddressType.HOUSE);
    }

}