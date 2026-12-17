package de.komoot.photon.query;

import io.javalin.http.Context;
import org.jspecify.annotations.NullMarked;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Factory for lookup requests of the form {@code /lookup?ids=N123,W456,R789}.
 */
@NullMarked
public class LookupRequestFactory extends RequestFactoryBase implements RequestFactory<LookupRequest> {
    private static final Set<String> LOOKUP_PARAMETERS = Set.of("ids", "lang", "debug", "geometry");
    private static final Pattern OSM_REF_PATTERN = Pattern.compile("([NWR])(\\d{1,18})");

    private final int maxIds;

    public LookupRequestFactory(Set<String> supportedLanguages, String defaultLanguage, int maxIds, boolean supportGeometries) {
        super(supportedLanguages, defaultLanguage, maxIds, supportGeometries);
        this.maxIds = maxIds;
    }

    @Override
    public LookupRequest create(Context context) {
        checkParams(context, LOOKUP_PARAMETERS);

        final String idsParam = context.queryParam("ids");
        if (idsParam == null || idsParam.isBlank()) {
            throw new BadRequestException(400, "Missing parameter 'ids'.");
        }

        // Use a linked set to remove duplicates while keeping the order.
        final var refs = new LinkedHashSet<LookupRequest.OsmRef>();
        for (var part : idsParam.split(",")) {
            final var trimmed = part.trim().toUpperCase(Locale.ROOT);
            if (trimmed.isEmpty()) {
                continue;
            }
            final var matcher = OSM_REF_PATTERN.matcher(trimmed);
            if (!matcher.matches()) {
                throw new BadRequestException(400, "Invalid OSM ID '" + part.trim()
                        + "'. Expected format: N123, W123 or R123.");
            }
            refs.add(new LookupRequest.OsmRef(matcher.group(1), Long.parseLong(matcher.group(2))));
        }

        if (refs.isEmpty()) {
            throw new BadRequestException(400, "Missing parameter 'ids'.");
        }
        if (refs.size() > maxIds) {
            throw new BadRequestException(400, "Too many IDs. At most " + maxIds + " IDs are allowed.");
        }

        final var request = new LookupRequest(new ArrayList<>(refs));
        completeBaseRequest(request, context);
        // completeBaseRequest resets dedupe to its default. Lookups must never dedupe.
        request.setDedupe(false);

        return request;
    }
}
