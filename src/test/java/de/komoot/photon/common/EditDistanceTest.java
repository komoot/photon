package de.komoot.photon.common;

import de.komoot.photon.analyzer.normalization.Normalizer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.*;

class EditDistanceTest {
    private static final Normalizer norm = Normalizer.fromICURules("match-rules",
            List.of("::lower",
                    ":: NFKC",
                    "[^[:alnum:] [:Canonical_Combining_Class=Virama:] [,]]+ > ' '",
                    ":: NFD"));

    static Stream<Arguments> testDistance() {
        return Stream.of(
                Arguments.of(0, "foo", "foo"),
                Arguments.of(2, "foo", "foot"),
                Arguments.of(2, "foot", "foo"),
                Arguments.of(3, "foot", "foto"),
                Arguments.of(0, "alpha", "alpha"),
                Arguments.of(3, "elbe", "eble"),
                Arguments.of(2, "elben", "elbe"),
                Arguments.of(0, "Berli", "Berli"),
                Arguments.of(2, "Belli", "Berli"),
                Arguments.of(3, "Breli", "Berli"),
                Arguments.of(1, "Berli House", "Berli"),
                Arguments.of(2, "Berlinale", "Berli")
        );
    }

    @ParameterizedTest
    @MethodSource
    void testDistance(int dist, String expected, String actual) {
        assertThat(EditDistance.prefixDistance(actual, expected)).isEqualTo(dist);
    }


    static Stream<Arguments> withDiacritics() {
        return Stream.of(
                Arguments.of(1, "Fön", "fon"),
                Arguments.of(1, "Fön", "foen"),
                Arguments.of(2, "Fõn", "foen"),
                Arguments.of(2, "Fon", "fön"),
                Arguments.of(2, "Fõn", "fön"),
                Arguments.of(2, "Foen", "Fön")
                );
    }

    static Stream<Arguments> withSpaces() {
        return Stream.of(
                Arguments.of(0, "L`amour", "l'amour"),
                Arguments.of(2, "McDonald's", "Mc Donalds"),
                Arguments.of(1, "Hauptstrasse", "Haupt-Strasse"),
                Arguments.of(1, "Haupt-Strasse", "Hauptstrasse")
                );
    }

    @ParameterizedTest
    @MethodSource("withDiacritics")
    @MethodSource("withSpaces")
    void testDistanceNormalized(int dist, String expected, String actual) {
        assertThat(EditDistance.prefixDistance(
                norm.transform(actual), norm.transform(expected)))
                .isEqualTo(dist);
    }

    static Stream<Arguments> osloAir() {
        return Stream.of(
                Arguments.of(11, "Hotel Oslo Air", "oslo air"),
                Arguments.of(2, "Oslo Airport", "oslo air"),
                Arguments.of(1, "Oslo Air Hotel", "oslo air"),
                Arguments.of(0, "Oslo Air", "oslo air")
        );
    }

    @ParameterizedTest
    @MethodSource("osloAir")
    void testDistanceNormalizedWithPreifx(int dist, String expected, String actual) {
        assertThat(EditDistance.prefixDistance(
                norm.transform(actual), norm.transform(expected)))
                .isEqualTo(dist);
    }

    static Stream<Arguments> testInQueryDistanceFullSearch() {
        return Stream.of(
                Arguments.of(0, 0, 6, "madrid,spain", "madrid"),
                Arguments.of(0, 7, 12, "madrid,spain", "spain"),
                Arguments.of(3, 7, 12, "madrid,spain", "madrid spain"),
                Arguments.of(1, 0, 12, "madrid,spain", "madrid, spain"),
                Arguments.of(4, 7, 12, "madrid,spain", "spainad"),
                Arguments.of(6, 0, 6, "madrid,spain", "drid"),
                Arguments.of(4, 0, 6, "madrid,spain", "madr"),
                Arguments.of(6, 7, 12, "madrid,spain", "spain at sunset"),
                Arguments.of(6, 0, 6, "madrid,spain", "madrid at sunset"),
                Arguments.of(6, 7, 12, "madrid,spain", "sunset in spain"),
                Arguments.of(6, 0, 6, "madrid,spain", "sunset in madrid"),
                Arguments.of(12, 7, 12, "madrid,spain", "willow"),
                Arguments.of(3, 0, 13, "rue de gaulle", "rue charles de gaulle"),
                Arguments.of(3, 0, 8, "atlantic", "atlantic bridge")
        );
    }

    @ParameterizedTest
    @MethodSource
    void testInQueryDistanceFullSearch(int dist, int start, int end, String query, String term) {
        assertThat(EditDistance.inQueryDistance(query, term, true, false))
                .isEqualTo(new EditDistance.Match(dist, start, end));
    }


    static Stream<Arguments> testInQueryDistance() {
        return Stream.of(
                Arguments.of(6, 0, 6, "madrid,spain", "madridigo"),
                Arguments.of(2, 7, 12, "madrid,spain", "spainade"),
                Arguments.of(1, 7, 12, "madrid,spain", "spain at sunset"),
                Arguments.of(6, 0, 6, "madrid,spain", "madrid at sunset"),
                Arguments.of(8, 7, 12, "madrid,spain", "ainullo"),
                Arguments.of(5, 0, 8, "oslo air", "scandic oslo airport"),
                Arguments.of(1, 0, 8, "atlantic", "atlantic bridge")
        );
    }

    @ParameterizedTest
    @MethodSource
    void testInQueryDistance(int dist, int start, int end, String query, String term) {
        assertThat(EditDistance.inQueryDistance(query, term, false, false))
                .isEqualTo(new EditDistance.Match(dist, start, end));
    }

    static Stream<Arguments> testInQueryAlmostEqualFullSearch() {
        return Stream.of(
                Arguments.of(0, 0, 2, "3a main street", "3a"),
                Arguments.of(1, 0, 2, "3a main street", "3 a"),
                Arguments.of(100, 8, 14, "3a main street", "3"),
                Arguments.of(0, 0, 2, "17 main street", "17"),
                Arguments.of(100, 8, 14, "17 main street", "173"),
                Arguments.of(100, 8, 14, "17 main street", "18"),
                Arguments.of(100, 8, 14, "17 main street", "17a"),
                Arguments.of(3, 0, 2, "17 main street", "17 a"),
                Arguments.of(0, 12, 14, "main street 17", "17"),
                Arguments.of(0, 12, 14, "main street 17,boogoo", "17"),
                Arguments.of(0, 0, 2, "17,main street", "17")
        );
    }

    @ParameterizedTest
    @MethodSource
    void testInQueryAlmostEqualFullSearch(int dist, int start, int end, String query, String term) {
        assertThat(EditDistance.inQueryDistance(query, term, true, true))
                .isEqualTo(new EditDistance.Match(dist, start, end));
    }

    static Stream<Arguments> testInQueryAlmostEqual() {
        return Stream.of(
                Arguments.of(0, 0, 2, "17 main street", "17"),
                Arguments.of(0, 12, 14, "main street 17,boogoo", "17"),
                Arguments.of(100, 7, 13, "1 main street", "17"),
                Arguments.of(2, 12, 13, "main street 1", "17")
        );
    }

    @ParameterizedTest
    @MethodSource
    void testInQueryAlmostEqual(int dist, int start, int end, String query, String term) {
        assertThat(EditDistance.inQueryDistance(query, term, false, true))
                .isEqualTo(new EditDistance.Match(dist, start, end));
    }
}