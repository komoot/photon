package de.komoot.photon.query;

import org.jspecify.annotations.NullMarked;

import java.util.List;

/**
 * Request for looking up places by their OSM type and ID.
 */
@NullMarked
public class LookupRequest extends RequestBase {
    public static final int MAX_DOCS_PER_OSM_OBJECT = 10;

    public record OsmRef(String type, long id) {
        @Override
        public String toString() {
            return type + id;
        }
    }

    private final List<OsmRef> osmRefs;

    public LookupRequest(List<OsmRef> osmRefs) {
        this.osmRefs = List.copyOf(osmRefs);
        final int maxDocs = Math.max(1, this.osmRefs.size() * MAX_DOCS_PER_OSM_OBJECT);
        setLimit(maxDocs, maxDocs);
        setDedupe(false);
    }

    public List<OsmRef> getOsmRefs() {
        return osmRefs;
    }
}
