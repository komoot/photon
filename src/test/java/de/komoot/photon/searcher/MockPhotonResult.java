package de.komoot.photon.searcher;

import de.komoot.photon.opensearch.DocFields;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.Map;

@NullMarked
public class MockPhotonResult implements PhotonResult {

    final Map<String, Object> data = new HashMap<>();
    final double[] coordinates = new double[]{42, 21};
    final double[] extent = new double[]{0, 1, 2, 3};
    final Map<String, String> localized = new HashMap<>();
    double importance = 0.5;
    double score = 0.0;

    public MockPhotonResult() {}

    public MockPhotonResult(double importance) {
        this.importance = importance;
    }

    @Override
    public double getScore() {
        return score;
    }

    @Override
    public void adjustScore(double difference, String source) {
        score += difference;
    }

    @Override
    @Nullable
    public Object get(String key) {
        return data.get(key);
    }

    @Override
    public double getImportance() {
        return importance;
    }

    @Override
    @Nullable
    public String getLocalised(String key, String language, String... altNames) {
        return getLocalisedWithFallback(key, language, null, altNames);
    }

    @Override
    @Nullable
    public String getLocalisedExact(String key, String language) {
        return localized.get(key + "||" + language);
    }

    @Override
    @Nullable
    public String getLocalisedWithFallback(String key, String language, @Nullable String fallbackLanguage, String... altNames) {
        var name = localized.get(key + "||" + language);
        if (name != null) {
            return name;
        }
        if (fallbackLanguage != null && !fallbackLanguage.equals(language)) {
            name = localized.get(key + "||" + fallbackLanguage);
            if (name != null) {
                return name;
            }
        }
        name = localized.get(key + "||default");
        if (name != null) {
            return name;
        }
        for (var nameKey : altNames) {
            name = localized.get(key + "||" + nameKey);
            if (name != null) {
                return name;
            }
        }
        return null;
    }

    @Override
    public double[] getCoordinates() {
        return coordinates;
    }

    @Override
    public double @Nullable [] getExtent() {
        return extent;
    }

    @Override
    public Map<String, Object> getRawData() {
        return Map.of();
    }

    public MockPhotonResult put(String key, Object value) {
        data.put(key, value);
        return this;
    }

    public MockPhotonResult putName(String lang, String value) {
        putLocalized(DocFields.NAME, lang, value);
        return this;
    }

    public MockPhotonResult putLocalized(String key, String lang, String value) {
        localized.put(key + "||" + lang, value);
        return this;
    }

    public MockPhotonResult putGeometry(String geometry) {
        data.put("geometry", JsonMapper.shared().readValue(geometry, Map.class));
        return this;
    }

}
