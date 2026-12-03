package de.komoot.photon.searcher;

import de.komoot.photon.nominatim.model.PostcodeUtils;
import de.komoot.photon.opensearch.DocFields;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.*;
import java.util.regex.Pattern;

@NullMarked
public class QueryReranker {
    private static final Pattern WORD_BREAK_PATTERN = Pattern.compile("[-,.: ]+");
    private final String query;
    private final String language;
    private final String fallbackLanguage;
    private final boolean isMultiTermQuery;
    private final boolean isFullQuery;
    @Nullable Map<String, String> synonyms;

    public QueryReranker(String query, String language, String fallbackLanguage,
                         @Nullable Map<String, String> synonyms) {
        this.synonyms = synonyms;
        this.query = normalizeWithSynonyms(query);
        this.language = language;
        this.fallbackLanguage = fallbackLanguage;
        this.isMultiTermQuery = query.indexOf(',') >= 0;
        this.isFullQuery = query.endsWith(" ");
    }

    public void rerank(List<? extends PhotonResult> results) {
        if (!query.isEmpty()) {
            for (var result : results) {
                result.adjustScore(Math.max(rescore(result), altNamePrefixScore(result)), "query reranking");
            }
        }
    }

    private double altNamePrefixScore(PhotonResult result) {
        var altNames = result.getLocalised(DocFields.NAME, "alt");
        if (altNames == null || isMultiTermQuery || isFullQuery || query.length() < 5) {
            return 0.0;
        }
        for (var name : altNames.split(";")) {
            if (normalizeWithSynonyms(name).startsWith(query)) {
                return 0.7;
            }
        }
        return 0.0;
    }

    private double rescore(PhotonResult result) {
        var localeName = result.getLocalisedWithFallback(DocFields.NAME, language, fallbackLanguage, GeoJsonFormatter.NAME_PRECEDENCE);
        if (localeName != null) {
            localeName = normalizeWithSynonyms(localeName);
            if (!isMultiTermQuery) {
                if (query.equals(localeName)) {
                    return 1.0;
                }
                if (localeName.startsWith(query)) {
                    if (localeName.charAt(query.length()) == ' ') {
                        return 0.9;
                    }
                    if (!isFullQuery) {
                        return 0.8;
                    }
                }
            }
        }

        double matches = 0.0;
        var todo = new StringBuilder(" " + query + " ");
        var resultTerms = new ArrayList<String>();

        var ccMatch = matchCountry(todo, (String) result.get(DocFields.COUNTRYCODE));
        if (ccMatch <= 0.0) {
            ccMatch = matchCountry(todo, result.getLocalised(DocFields.COUNTRY, language));
            if (ccMatch <= 0.0) {
                ccMatch = matchCountry(todo, result.getLocalised(DocFields.COUNTRY, "default"));
            }
        }
        matches += 0.85 * ccMatch;


        var hnrMatchScore = matchHousenumber(todo, result);
        var streetName = result.getLocalisedWithFallback(DocFields.STREET, language, fallbackLanguage);
        if (streetName != null) {
            streetName = normalizeWithSynonyms(streetName);
        }

        if (hnrMatchScore > 0.0) {
            matches += hnrMatchScore;
            matches += matchMainTerm(todo, streetName);
            if (localeName != null) {
                resultTerms.add(localeName);
            }
            resultTerms.addAll(secondaryNames(result));
        } else {
            var mainMatch = matchMainTerm(todo, localeName);
            for (var name: secondaryNames(result)) {
                if (mainMatch > 0.0) {
                    break;  // only one of the names can be a match
                }
                mainMatch = matchMainTerm(todo, name) * 0.9;
            }
            matches += mainMatch;
            if (streetName != null) {
                resultTerms.add(streetName);
            }
        }

        if (todo.toString().isBlank()) {
            return 0.8 * matches / query.length();
        }

        // address parts, we want to rematch in the query
        mapNames(result.getLocalisedWithFallback(DocFields.CITY, language, fallbackLanguage), resultTerms);
        mapNames(result.getLocalisedWithFallback(DocFields.STATE, language, fallbackLanguage), resultTerms);
        mapNames(result.getLocalisedWithFallback(DocFields.COUNTY, language, fallbackLanguage), resultTerms);
        mapNames(result.getLocalisedWithFallback(DocFields.DISTRICT, language, fallbackLanguage), resultTerms);
        var postcode = (String) result.get(DocFields.POSTCODE);
        if (postcode != null) {
            mapNames(postcode, resultTerms);
            mapNames(PostcodeUtils.postcodeAltName(postcode), resultTerms);
        }
        mapNames(result.getLocalised(DocFields.CITY, "default"), resultTerms);
        mapNames(result.getLocalised(DocFields.STATE, "default"), resultTerms);
        mapNames(result.getLocalised(DocFields.COUNTY, "default"), resultTerms);

        var rematchWords = new ArrayList<String>();
        // first try to match the full words, keep address parts that do not match
        for (var term : resultTerms) {
            var idx = todo.indexOf(" " + term + " ");
            if (idx >= 0) {
                matches += 0.8 * term.length();
                todo.delete(idx + 1, idx + term.length() + 2);
                if (todo.toString().isBlank()) {
                    return 0.8 * matches / query.length();
                }
                continue;
            }
            rematchWords.addAll(Arrays.asList(term.split(" ")));
        }

        // still query left to do, try prefix matching on remaining parts
        for (var w : todo.toString().strip().split(" +")) {
            for (var term : rematchWords) {
                if (term.startsWith(w)) {
                    matches += 0.4 * w.length();
                    break;
                }
            }
        }

        if (matches == 0.0) {
            // Not matching at all, still give it a slight boost when it is important.
            return 0.5 * result.getImportance();
        }

        return 0.8 * matches / query.length();
    }

    private double matchMainTerm(StringBuilder todo, @Nullable String name) {
        if (name == null) {
            return 0.0;
        }

        var idx = todo.indexOf(" " + name + " ");
        if (idx >= 0) {
            todo.delete(idx + 1, idx + name.length() + 2);
            return name.length();
        }

        var rematchWords = name.split(" +");

        double matches = 0.0;

        if (rematchWords.length > 1) {
            for (var term : rematchWords) {
                idx = todo.indexOf(" " + term + " ");
                if (idx >= 0) {
                    todo.delete(idx + 1, idx + term.length() + 2);
                    matches += term.length();
                }
            }
        }

        return matches * 0.6;
    }

    private double matchHousenumber(StringBuilder todo, PhotonResult result) {
        var hnr = (String) result.get(DocFields.HOUSENUMBER);

        if (hnr != null) {
            var norm = normalize(hnr);
            var idx = todo.indexOf(" " + norm + " ");
            if (idx >= 0) {
                todo.delete(idx + 1, idx + norm.length() + 2);
                return norm.length();
            }

            var spaceIdx = norm.indexOf(' ');
            if (spaceIdx > 0) {
                idx = todo.indexOf(" " + norm.substring(0, spaceIdx + 1));
                if (idx > 0) {
                    todo.delete(idx + 1, idx + spaceIdx + 1);
                    return 0.5 * spaceIdx;
                }
            }
        }

        return 0.0;
    }

    private double matchCountry(StringBuilder todo, @Nullable String name) {
        if (name != null) {
            var norm = " " + normalizeWithSynonyms(name) + " ";

            if (norm.length() < todo.length()) {
                var todoAsString = todo.toString();
                if (todoAsString.startsWith(norm)) {
                    todo.delete(0, norm.length() - 1);
                    return norm.length() - 2;
                }
                if (todoAsString.endsWith(norm)) {
                    todo.delete(todo.length() - norm.length() + 1, todo.length());
                    return norm.length() - 2;
                }
            }
        }

        return 0.0;
    }

    private String normalizeWithSynonyms(String in) {
        var norm = normalize(in);
        if (synonyms == null || norm.isEmpty()) {
            return norm;
        }

        var out = new StringBuilder(norm.length());
	    for (var term : norm.split(" ")) {
	        if (!out.isEmpty()) {
	            out.append(' ');
	        }
	        out.append(synonyms.getOrDefault(term, term));
	    }

        return out.toString();
    }

    static private String normalize(String in) {
        return WORD_BREAK_PATTERN.matcher(in.toLowerCase()).replaceAll(" ").strip();
    }

    private List<String> secondaryNames(PhotonResult result) {
        var out = new ArrayList<String>();

        mapNames(result.getLocalised(DocFields.NAME, "default"), out);
        mapNames(result.getLocalised(DocFields.NAME, "alt"), out);

        return out;
    }

    private void mapNames(@Nullable String in, ArrayList<String> list) {
        if (in != null) {
            for (var s : in.split(";")) {
                var finname = normalizeWithSynonyms(s);
                if (!finname.isEmpty()) {
                    list.add(finname);
                }
            }
        }
    }

    @Nullable public static Map<String, String> synonymMap(List<String> synonyms) {
	    var map = new HashMap<String, String>();

        for (var rule : synonyms) {
            String canonical = null;
            for (var term : rule.split(",")) {
                var norm = normalize(term);
                if (!norm.isEmpty()) {
                    if (canonical == null) {
                        canonical = norm;
                    }
                    map.put(norm, canonical);
                }
            }
        }

	    return map.isEmpty() ? null : map;

    }

}
