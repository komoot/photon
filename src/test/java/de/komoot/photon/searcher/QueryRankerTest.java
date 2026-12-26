package de.komoot.photon.searcher;

import de.komoot.photon.ConfigSynonyms;
import de.komoot.photon.analyzer.config.AnalyzerConfig;
import de.komoot.photon.opensearch.DocFields;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.List;

public class QueryRankerTest {
    private static final List<String> RERANK_NORMALIZER_RULES = AnalyzerConfig.createDefault().getRerankNormalizerRules();

    private QueryReRankerAssert assertThatDefaultReranker() {
        return QueryReRankerAssert.assertThat(new QueryReranker("default", RERANK_NORMALIZER_RULES, null));
    }

    private QueryReRankerAssert assertThatRerankerWithSynonyms(String... synonyms) {
        var synCfg = new ConfigSynonyms();
        synCfg.setSearchSynonyms(Arrays.stream(synonyms).toList());
        return QueryReRankerAssert.assertThat(new QueryReranker("default", RERANK_NORMALIZER_RULES, synCfg));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Munich Main Station", "munich main station", "munich  main station"})
    void testSimpleNameFullMatch(String query) {
        assertThatDefaultReranker()
                .resultScore(query, "en",
                        new MockPhotonResult()
                                .putName("default", "München Hbf")
                                .putName("en", "Munich Main Station"))
                .isEqualTo(1.0);

    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "default", "alt"})
    void testPartialNameMatchIsLessThanFullMatch(String lang) {
        assertThatDefaultReranker()
                .ranksResultsInOrder("munich main", "en",
                        new MockPhotonResult().putName(lang, "Munich Main"),
                        new MockPhotonResult().putName(lang, "Munich Main Station")
                );

        assertThatDefaultReranker()
                .ranksResultsInOrder("munich main", "en",
                        new MockPhotonResult().putName(lang, "Munich Main"),
                        new MockPhotonResult().putName(lang, "Munich Main S"),
                        new MockPhotonResult().putName(lang, "Munich Mains")
                );

        assertThatDefaultReranker()
                .ranksResultsInOrder("munich main station", "en",
                        new MockPhotonResult().putName(lang, "Munich Main Station"),
                        new MockPhotonResult().putName(lang, "Main Station Munich"),
                        new MockPhotonResult().putName(lang, "Munich Station")
                );
    }

    @Test
    void testLocalizedPreferred() {
        assertThatDefaultReranker()
                .ranksResultsInOrder("foobar", "en",
                        new MockPhotonResult()
                                .putName("en", "foobar")
                                .putName("default", "fuubaz"),
                        new MockPhotonResult()
                                .putName("default", "foobar")
                                .putName("en", "foobar street"),
                        new MockPhotonResult()
                                .putName("default", "foobar")
                                .putName("en", "fuubaz")
                );
    }

    @ParameterizedTest
    @ValueSource(strings = {"Oslo, Norge", "Oslo Norway", "Oslo, no",
                            "Norge Oslo", "Norway Oslo", "no, oslo"})
    void testScoreCountryBetterThanAddress(String query) {
        assertThatDefaultReranker()
                .ranksResultsInOrder(query, "en",
                        new MockPhotonResult()
                                .putName("default", "Oslo")
                                .putLocalized(DocFields.COUNTRY, "default", "Norge")
                                .putLocalized(DocFields.COUNTRY, "en", "Norway")
                                .put(DocFields.COUNTRYCODE, "no"),
                        new MockPhotonResult()
                                .putName("default", "Oslo")
                                .putLocalized(DocFields.CITY, "default", "Norge")
                                .putLocalized(DocFields.CITY, "en", "Norway")
                                .putLocalized(DocFields.DISTRICT, "default", "no")
                );
    }

    @ParameterizedTest
    @ValueSource(strings = {"Oslo, Norge, foo", "Oslo Norway foo", "Oslo, no 3",
            "i Norge Oslo", "in Norway Oslo", "23 no, oslo"})
    void testScoreCountryWorseThanAddressInMiddleOfQuery(String query) {
        assertThatDefaultReranker()
                .ranksResultsInOrder(query, "en",
                        new MockPhotonResult()
                                .putName("default", "Oslo")
                                .putLocalized(DocFields.CITY, "default", "Norge")
                                .putLocalized(DocFields.CITY, "en", "Norway")
                                .putLocalized(DocFields.DISTRICT, "default", "no"),
                        new MockPhotonResult()
                                .putName("default", "Oslo")
                                .putLocalized(DocFields.COUNTRY, "default", "Norge")
                                .putLocalized(DocFields.COUNTRY, "en", "Norway")
                                .put(DocFields.COUNTRYCODE, "no")
                );
    }

    @Test
    void testDoNotMatchCountryOnFullQuery() {
        assertThatDefaultReranker()
                .resultScore("liechtenstein", "de",
                        new MockPhotonResult(0.0).putLocalized(DocFields.COUNTRY, "de", "liechtenstein"))
                .isLessThan(0.5);
    }

    @Test
    void testDoNotMatchCountryCodeOnFullQuery() {
        assertThatDefaultReranker()
                .resultScore("li", "de",
                        new MockPhotonResult(0.0).put(DocFields.COUNTRYCODE, "li"))
                .isEqualTo(0.0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "default"})
    void testHousenumberRankingPreferStreetMatch(String lang) {
        assertThatDefaultReranker()
                .ranksResultsInOrder("12 main", lang,
                        new MockPhotonResult()
                                .put(DocFields.HOUSENUMBER, "12")
                                .putLocalized(DocFields.STREET, "default", "Main"),
                        new MockPhotonResult()
                                .put(DocFields.HOUSENUMBER, "12")
                                .putLocalized(DocFields.STREET, "default", "Church Street")
                                .putName("default", "Main")
                );

    }

    @Test
    void testHousenumberFullMatchPrefered() {
        assertThatDefaultReranker()
                .ranksResultsInOrder("12 main", "default",
                        new MockPhotonResult()
                                .put(DocFields.HOUSENUMBER, "12")
                                .putLocalized(DocFields.STREET, "default", "Main"),
                        new MockPhotonResult()
                                .put(DocFields.HOUSENUMBER, "12 A")
                                .putLocalized(DocFields.STREET, "default", "Main")
                        );
    }

    @Test
	void testSynonymTermCountsAsAMatch() {
        assertThatRerankerWithSynonyms("gt,gate,gata")
                .resultScore("karl johans gt", "no",
                        new MockPhotonResult().putName("no", "Karl Johans gate"))
                .isEqualTo(1.0);

        assertThatRerankerWithSynonyms("gt,gate,gata")
                .resultScore("karl johans gt.", "no", new MockPhotonResult().putName("no", "Karl Johans gate"))
                .isEqualTo(1.0);
	}


    @Test
	void testSynonymMatchOutranksPartialMatch() {
        assertThatRerankerWithSynonyms("kirke,kyrkje")
	            .ranksResultsInOrder("askvoll kirke", "no",
	                    new MockPhotonResult().putName("no", "Askvoll kyrkje"),
	                    new MockPhotonResult().putName("no", "Askvoll skule"));
	}


    @Test
	void testWithoutSynonymsTermIsNotCredited() {
        assertThatDefaultReranker()
	            .ranksResultsInOrder("karl johans gt", "no",
	                    new MockPhotonResult().putName("no", "Karl Johans gt"),
	                    new MockPhotonResult().putName("no", "Karl Johans gate"));
	}

    @Test
    void testAltNamePrefixBelowNamePrefix() {
        assertThatDefaultReranker()
                .ranksResultsInOrder("garderm", "no",
                        new MockPhotonResult().putName("default", "Gardermoen Raceway"),
                        new MockPhotonResult()
                                .putName("default", "Oslo lufthavn")
                                .putName("alt", "Oslo Airport;Gardermoen"),
                        new MockPhotonResult().putName("default", "Oslo lufthavn")
                );
    }

    @Test
    void testAltNameWordMatchBeatsAltNamePrefix() {
        assertThatDefaultReranker()
                .ranksResultsInOrder("gardermoen", "no",
                        new MockPhotonResult()
                                .putName("default", "Oslo lufthavn")
                                .putName("alt", "Gardermoen"),
                        new MockPhotonResult()
                                .putName("default", "Oslo lufthavn")
                                .putName("alt", "Gardermoen stasjon")
                );
    }

    @Test
    void testFullAddress() {
        assertThatDefaultReranker()
                .ranksResultsInOrder("22 A Rue Kling Molsheim", "default",
                        new MockPhotonResult()
                                .put(DocFields.HOUSENUMBER, "22a")
                                .putLocalized(DocFields.STREET, "default", "Rue Kling")
                                .putLocalized(DocFields.CITY, "default", "Molsheim")
                                .putLocalized(DocFields.COUNTY, "default", "Bas-Rhin")
                                .putLocalized(DocFields.STATE, "default", "Grand Est")
                                .putLocalized(DocFields.COUNTRY, "default", "France")
                                .put(DocFields.COUNTRYCODE, "FR"),
                        new MockPhotonResult()
                                .putName("default", "Hasenclever Lydie")
                                .put(DocFields.HOUSENUMBER, "22")
                                .putLocalized(DocFields.STREET, "default", "Rue de l'Ehn")
                                .putLocalized(DocFields.CITY, "default", "Klingenthal")
                                .putLocalized(DocFields.COUNTY, "default", "Bas-Rhin")
                                .putLocalized(DocFields.STATE, "default", "Grand Est")
                                .putLocalized(DocFields.COUNTRY, "default", "France")
                                .put(DocFields.COUNTRYCODE, "FR")
                        );
    }

    @Test
    void testShortQueryPrefixMatchUsesSameDistanceScaleAsLongerQuery() {
        // A plain prefix match should score 0.8 whether the query is shorter
        // than 5 characters or not. Dividing the prefix distance by 8 made
        // "berg" -> "Bergen" score 0.75, while "berge" -> "Bergen" scored 0.8.
        assertThatDefaultReranker()
                .resultScore("berg", "default",
                        new MockPhotonResult().putName("default", "Bergen"))
                .isEqualTo(0.8);

        assertThatDefaultReranker()
                .resultScore("berge", "default",
                        new MockPhotonResult().putName("default", "Bergen"))
                .isEqualTo(0.8);
    }

}
