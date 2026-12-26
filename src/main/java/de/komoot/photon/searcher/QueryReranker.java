package de.komoot.photon.searcher;

import de.komoot.photon.ConfigSynonyms;
import de.komoot.photon.analyzer.normalization.Normalizer;
import de.komoot.photon.common.EditDistance;
import de.komoot.photon.opensearch.DocFields;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.*;
import java.util.function.Consumer;

@NullMarked
public class QueryReranker {
    // Shared by short and full query scoring, so a prefix match scores the same for all query lengths.
    private static final double EDIT_DISTANCE_NORM = 10.0;

    private final Normalizer normalizer;
    private final String fallbackLanguage;
    private final List<String> nameVariants;

    public QueryReranker(String fallbackLanguage, List<String> normRules, @Nullable ConfigSynonyms synonyms) {
        this.normalizer = makeNormalizer(normRules, synonyms);
        this.fallbackLanguage = fallbackLanguage;

        if (fallbackLanguage.equals("default")) {
            nameVariants = List.of(fallbackLanguage, "alt");
        } else {
            nameVariants = List.of(fallbackLanguage, "default", "alt");
        }
    }

    public Consumer<PhotonResult> forQuery(String query, String language) {
        boolean multiPhrase = false;

        var normQuery = new StringBuilder();
        for (var part : query.split(",")) {
            var normPart = normalize(part);
            if (normPart != null) {
                if (!normQuery.isEmpty()) {
                    normQuery.append(',');
                    multiPhrase = true;
                }
                normQuery.append(normPart);
            }
        }

        if (normQuery.isEmpty()) {
            return p -> {};
        }

        boolean fullSearch = query.endsWith(" ");

        if (!multiPhrase && !fullSearch && normQuery.length() < 5) {
            return new ShortQueryScorer(normQuery.toString(), language);
        }

        return new FullQueryScorer(normQuery.toString(), language, fullSearch, multiPhrase);
    }

    @Nullable private String normalize(@Nullable String input) {
        if (input == null || input.isBlank()) {
            return null;
        }
        // surrounding spaces needed to make synonyms work
        var norm = normalizer.transform(" " + input + " ").strip();

        return norm.isEmpty() ? null : norm;
    }

    private Normalizer makeNormalizer(List<String> rerankRules, @Nullable ConfigSynonyms synonyms) {
        var icuRules = new ArrayList<>(rerankRules);

        if (synonyms != null && synonyms.getSearchSynonyms() != null) {
            var tempNorm = Normalizer.fromICURules("temp-synonym-normalizer", icuRules);

            for (var rule : synonyms.getSearchSynonyms()) {
                String canonical = null;
                for (var term : rule.split(",")) {
                    var norm = tempNorm.transform(term).strip();
                    if (!norm.isEmpty() && !norm.contains("'")) {
                        if (canonical == null) {
                            canonical = norm;
                        } else {
                            icuRules.add(String.format(" ' ' { '%s' } ' ' > '%s'", norm, canonical));
                        }
                    }
                }
            }
        }

        icuRules.add(":: NFD"); // mandatory for accent edit distance later
        return Normalizer.fromICURules("photon-reranker-norm", icuRules);
    }

    private abstract class Scorer implements Consumer<PhotonResult> {
        protected final String normQuery;
        protected final String language;

        protected Scorer(String normQuery, String language) {
            this.normQuery = normQuery;
            this.language = language;
        }

        @Override
        public void accept(PhotonResult result) {
            result.adjustScore(score(result), "query reranking (simple)");
        }

        abstract double score(PhotonResult result);

        @Nullable String getPrimaryName(PhotonResult result, String field) {
            return result.getLocalisedWithFallback(field, language, fallbackLanguage, GeoJsonFormatter.NAME_PRECEDENCE);
        }
    }

    private class ShortQueryScorer extends Scorer {
        private static final double MAX_SCORE_ALTNAME = 0.8;

        public ShortQueryScorer(String normQuery, String language) {
            super(normQuery, language);
        }

        @Override
        public double score(PhotonResult result) {
            Double maxScore = scoreName(getPrimaryName(result, DocFields.NAME), 1.0);
            if (maxScore != null && maxScore >= MAX_SCORE_ALTNAME) {
                return maxScore;
            }

            for (var key : nameVariants) {
                var name = result.getLocalised(DocFields.NAME, key);
                if (name != null) {
                    for (var simpleName : name.split(";")) {
                        Double score = scoreName(normalize(simpleName), MAX_SCORE_ALTNAME);
                        if (score != null) {
                            if (score >= MAX_SCORE_ALTNAME) {
                                return score;
                            }
                            if (maxScore == null || score > maxScore) {
                                maxScore = score;
                            }
                        }
                    }
                }
            }

            return maxScore == null ? 0.0 : maxScore;
        }

        @Nullable Double scoreName(@Nullable String name, double max) {
            String norm = normalize(name);
            if (norm != null) {
                return max - Integer.min(4, EditDistance.prefixDistance(normQuery, norm)) / EDIT_DISTANCE_NORM;
            }

            return null;
        }
    }

    private class FullQueryScorer extends Scorer {
        private final boolean fullSearch;
        private final boolean multiPhrase;
        private final Map<String, String> normalizerCache = new HashMap<>();

        private record WeightedString(String s, double weight) {}

        private class WeightedStrings extends ArrayList<WeightedString> {

            public void addDedupe(@Nullable String name, double weight) {
                var norm = normalizeCached(name);
                if (norm != null) {
                    for (var wn : this) {
                        if (wn.s.equals(norm)) {
                            return;
                        }
                    }
                    add(new WeightedString(norm, weight));
                }
            }
        }

        public FullQueryScorer(String normQuery, String language, boolean fullSearch, boolean multiPhrase) {
            super(normQuery, language);
            this.fullSearch = fullSearch;
            this.multiPhrase = multiPhrase;
        }

        @Override
        double score(PhotonResult result) {
            var names = getNormalizedResultNames(result, DocFields.NAME, 1.0);

            double maxScore = 0.0;
            if (!multiPhrase && !names.isEmpty()) {
                maxScore = fullQueryMatch(names);
                if (maxScore > 0.3) {
                    return maxScore;
                }
            }
            return Math.max(maxScore, new AddressMatch().score(result, names));
        }

        private List<WeightedString> getNormalizedResultNames(PhotonResult result, String field, double weight) {
            var names = new WeightedStrings();
            names.addDedupe(getPrimaryName(result, field), weight);

            for (var key : nameVariants) {
                var name = result.getLocalised(field, key);
                if (name != null) {
                    for (var simpleName : name.split(";")) {
                        names.addDedupe(simpleName, 0.8 * weight);
                    }
                }
            }
            return names;
        }

        @Nullable private String normalizeCached(@Nullable String input) {
            if (input == null || input.isBlank()) {
                return null;
            }

            return normalizerCache.computeIfAbsent(input.strip(), QueryReranker.this::normalize);
        }

        private double fullQueryMatch(List<WeightedString> names) {
            double maxScore = 0.0;
            var qlen = normQuery.length() - 2;
            int maxDist = Integer.min(normQuery.length(), 8);
            double scoreNorm = Double.max(maxDist, EDIT_DISTANCE_NORM);
            for (var name : names) {
                if (qlen < name.s.length()) {
                    var dist = EditDistance.prefixDistance(normQuery, name.s);
                    if (dist < maxDist) {
                        var score = name.weight * (1.0 - (dist / scoreNorm));
                        if (score >= 1.0) {
                            break;
                        }
                        if (score > maxScore) {
                            maxScore = score;
                        }
                    }
                }
            }

            return maxScore;
        }

        class AddressMatch {
            private static final String[] MAJOR_ADDRESS_FIELDS = {DocFields.CITY, DocFields.STATE};
            private static final String[] MINOR_ADDRESS_FIELDS = {DocFields.LOCALITY, DocFields.DISTRICT, DocFields.COUNTY};
            private double total = 0.0;
            private String leftQuery = normQuery;
            private boolean leftFullSearch = fullSearch;
            private final double scoreLen = normQuery.length();

            private double score(PhotonResult result, List<WeightedString> names) {
                if (!findInitial((String) result.get(DocFields.COUNTRYCODE))) {
                    matchInitial(getNormalizedResultNames(result, DocFields.COUNTRY, 1.0));
                }

                boolean needHousenumber = true;
                if (!names.isEmpty()) {
                    needHousenumber = !matchInQuery(names, false);
                    if (leftQuery.isEmpty()) {
                        return total;
                    }
                }

                var normHnr = normalize((String) result.get(DocFields.HOUSENUMBER));
                if (normHnr != null) {
                    needHousenumber = matchInQuery(List.of(new WeightedString(normHnr, 1.0)), true);
                }

                var normStreet = getNormalizedResultNames(result, DocFields.STREET, needHousenumber ? 1.0 : 0.8);
                if (!normStreet.isEmpty()) {
                    if (!matchInQuery(normStreet, false) && needHousenumber) {
                        return Double.max(0.0, total - 0.2);
                    }
                    if (leftQuery.isEmpty()) {
                        return total;
                    }
                } else if (needHousenumber) {
                    return Double.max(0.0, total - 0.2);
                }

                var normPostcode = normalize((String) result.get(DocFields.POSTCODE));
                if (normPostcode != null) {
                    matchInQuery(List.of(new WeightedString(normPostcode, 0.8)), true);
                    if (leftQuery.isEmpty()) {
                        return total;
                    }
                }

                for (var field: MAJOR_ADDRESS_FIELDS) {
                    var norm = getNormalizedResultNames(result, field, 0.8);
                    if (!norm.isEmpty()) {
                        matchInQuery(norm, false);
                        if (leftQuery.isEmpty()) {
                            return total;
                        }
                    }
                }

                for (var field: MINOR_ADDRESS_FIELDS) {
                    var norm = getNormalizedResultNames(result, field, 0.7);
                    if (!norm.isEmpty()) {
                        matchInQuery(norm, false);
                        if (leftQuery.isEmpty()) {
                            return total;
                        }
                    }
                }

                return total;
            }

            private boolean findInitial(@Nullable String name) {
                var normName = normalizeCached(name);
                if (normName != null) {
                    var qLen = leftQuery.length();
                    var nLen = normName.length();
                    if (qLen > nLen) {
                        if (leftQuery.endsWith(normName)) {
                            var prev = leftQuery.charAt(qLen - nLen - 1);
                            if (prev == ' ' || prev == ',') {
                                return cutMatch(0, qLen - nLen, qLen, 1.0);
                            }
                        }
                        if (leftQuery.startsWith(normName)) {
                            var next = leftQuery.charAt(nLen);
                            if (next == ' ' || next == ',') {
                                return cutMatch(0, 0, nLen, 1.0);
                            }
                        }
                    }
                }
                return false;
            }

            private void matchInitial(List<WeightedString> names) {
                EditDistance.Match max = null;
                double nameWeight = 0.0;
                for (var name : names) {
                    var dist = EditDistance.inQueryDistance(leftQuery, name.s, leftFullSearch, false);
                    if ((dist.start() == 0) ^ (dist.end() == leftQuery.length())) {
                        if (max == null || dist.dist() < max.dist()) {
                            max = dist;
                            nameWeight = name.weight;
                        }
                        if (dist.dist() == 0) {
                            break;
                        }
                    }
                }

                if (max != null) {
                    cutMatch(max.dist(), max.start(), max.end(), nameWeight);
                }
            }

            private boolean matchInQuery(List<WeightedString> names, boolean exact) {
                EditDistance.Match max = null;
                double nameWeight = 0.0;
                for (var name : names) {
                    var dist = EditDistance.inQueryDistance(leftQuery, name.s, leftFullSearch, exact);
                    if (max == null || dist.dist() < max.dist()) {
                        max = dist;
                        nameWeight = name.weight;
                    }
                    if (dist.dist() == 0) {
                        break;
                    }
                }

                return max != null && cutMatch(max.dist(), max.start(), max.end(), nameWeight);
            }

            private boolean cutMatch(int dist, int start, int end, double weight) {
                if (start < end) {
                    var len = end - start;
                    var score = 1.0 - (double) Integer.min(len, dist) / len;
                    if (score > 0.1) {
                        total += weight * score * len / scoreLen;
                        if (start == 0) {
                            leftQuery = leftQuery.substring(end).replaceFirst("^[ ,]+", "");
                        } else if (end == leftQuery.length()) {
                            leftQuery = leftQuery.substring(0, start).replaceFirst("[ ,]+$", "");
                            leftFullSearch = true;
                        } else {
                            leftQuery = leftQuery.substring(0, start).replaceFirst("[ ,]+$", "")
                                    + "," + leftQuery.substring(end).replaceFirst("^[ ,]+", "");
                        }
                        return true;
                    }
                }
                return false;
            }

        }
    }
}
