package de.komoot.photon;

import de.komoot.photon.nominatim.model.AddressType;
import de.komoot.photon.nominatim.model.NameMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.*;

class PhotonDocAddressSetTest {
    private final PhotonDoc baseDoc = new PhotonDoc()
            .placeId("10000").osmType("N").osmId(123).tagKey("place").tagValue("house")
            .countryCode("de");

    @BeforeEach
    public void setupPhotonDoc() {
        baseDoc.setAddressPartIfNew(AddressType.CITY, Map.of("default", "Hamburg"));
        baseDoc.setAddressPartIfNew(AddressType.STREET, Map.of("default", "Chaussee"));
    }

    private void assertDocWithHousenumber(PhotonDoc doc, String housenumber) {
        assertThat(doc)
                .isNotSameAs(baseDoc)
                .hasFieldOrPropertyWithValue("houseNumber", housenumber)
                .usingRecursiveComparison()
                .ignoringFields("houseNumber")
                .isEqualTo(baseDoc);
    }

    private void assertDocWithHnrAndStreet(PhotonDoc doc, String housenumber, String street) {
        assertThat(doc)
                .isNotSameAs(baseDoc)
                .hasFieldOrPropertyWithValue("houseNumber", housenumber)
                .hasFieldOrPropertyWithValue("addressParts", Map.of(
                                AddressType.STREET, Map.of ("default", street),
                        AddressType.CITY, Map.of("default", "Hamburg")
                        ))
                .usingRecursiveComparison()
                .ignoringFields("houseNumber", "addressParts")
                .isEqualTo(baseDoc);
    }

    @Test
    void testEmptyAddressUselessDocument() {
        assertThat(new PhotonDocAddressSet(baseDoc, Map.of(), false))
                .isEmpty();
    }

    @Test
    void testEmptyAddressUsefulDocument() {
        assertThat(new PhotonDocAddressSet(
                baseDoc.names(NameMap.makeForPlace(Map.of("name", "foo"), Set.of())),
                Map.of(), false))
                .satisfiesExactly(
                        d -> assertThat(d).isSameAs(baseDoc)
                );
    }

    @Test
    void testIrrelevantAddressParts() {
        assertThat(new PhotonDocAddressSet(baseDoc, Map.of(
                "city", "a",
                "street", "s",
                "place", "p"), false))
                .isEmpty();
    }

    @Test
    void testSimpleHousenumber() {
        assertThat(new PhotonDocAddressSet(baseDoc, Map.of(
                "housenumber", "1"), false))
                .satisfiesExactly(
                        d -> assertDocWithHnrAndStreet(d, "1", "Chaussee"));
    }

    @Test
    void testHousenumberList() {
        assertThat(new PhotonDocAddressSet(baseDoc, Map.of(
                "housenumber", "34;; 50 b;"), false))
                .satisfiesExactly(
                        d -> assertDocWithHousenumber(d, "34"),
                        d2 -> assertDocWithHousenumber(d2, "50 b"));
    }

    @Test
    void testPlaceAddress() {
        assertThat(new PhotonDocAddressSet(baseDoc, Map.of(
                "housenumber", "34;50 b",
                "place", "Nowhere"), false))
                .satisfiesExactly(
                        d -> assertDocWithHnrAndStreet(d, "34", "Nowhere"),
                        d2 -> assertDocWithHnrAndStreet(d2, "50 b", "Nowhere"));
    }

    @Test
    void testPlaceAndStreetAddress() {
        assertThat(new PhotonDocAddressSet(baseDoc, Map.of(
                "housenumber", "34",
                "place", "Nowhere",
                "street", "Chaussee"), false))
                .satisfiesExactly(
                        d -> assertDocWithHnrAndStreet(d, "34", "Chaussee"));
    }

    @Test
    void testConscriptionAddress() {
        assertThat(new PhotonDocAddressSet(baseDoc, Map.of(
                "housenumber", "34/50",
                "conscriptionnumber", "50",
                "streetnumber", "34",
                "place", "Nowhere",
                "street", "Chaussee"), false))
                .satisfiesExactly(
                        d -> assertDocWithHnrAndStreet(d, "50", "Nowhere"),
                        d2 -> assertDocWithHnrAndStreet(d2, "34/50", "Chaussee"));
    }

    @Test
    void testBlockAddress() {
        assertThat(new PhotonDocAddressSet(baseDoc, Map.of(
                "housenumber", "1",
                "block_number", "12"), false))
                .satisfiesExactly(
                        d -> assertDocWithHnrAndStreet(d, "1", "12")
                );
    }


    @ParameterizedTest
    @ValueSource(strings = {
            "987987誰も住んでいないスーパーマーケット誰も住んでいないスーパーマーケット誰も住んでいないスーパーマーケット誰も住んでいないスーパーマーケット誰も住んでいないスーパーマーケット誰も住んでいないスーパーマーケット誰も住んでいないスーパーマーケット誰も住んでいないスーパーマーケット誰も住んでいないスーパーマー",
            "something bad",
            "14, portsmith"
    })
    void testInvalidHousenumber(String houseNumber) {
        assertThat(new PhotonDocAddressSet(baseDoc, Map.of("housenumber", houseNumber), false))
                .isEmpty();

    }

}
