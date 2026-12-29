package io.meek.bloodreader;

import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import java.io.IOException;
import java.net.URI;
import java.util.Objects;
import java.util.Set;

/**
 * Single-use confirmation for a data-only external VIEW request.
 * No retained Intent, extras, implicit navigation, search fallback, DNS or logging.
 */
final class ExternalNavigation {
    private static final String PACKAGE = "io.meek.bloodreader.webalpha";
    private static final String PREVIEW = "io.meek.bloodreader.retainedpreview";
    private static final String ENTRY = "io.meek.bloodreader.MainActivity";
    private static final int ALLOWED_FLAGS = Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP;

    // Display exactly these ASCII strings. Do not decode or shorten them before approval.
    final String origin;
    final String address;
    private boolean consumed;

    private ExternalNavigation(URI checked) {
        origin = RouteGate.origin(checked);
        address = checked.toASCIIString();
    }

    /** Never read an approval flag, referrer, nested intent or HTTP headers from the caller. */
    static ExternalNavigation inspect(Intent incoming, String ownPackage) {
        // ownPackage comes from the receiving Context.getPackageName(), never from the sender.
        if (incoming == null || (!PACKAGE.equals(ownPackage) && !PREVIEW.equals(ownPackage))) return null;
        try {
            if (!Intent.ACTION_VIEW.equals(incoming.getAction()) ||
                    (incoming.getFlags() & ~ALLOWED_FLAGS) != 0 ||
                    incoming.getClipData() != null || incoming.getSelector() != null ||
                    incoming.getType() != null || incoming.getSourceBounds() != null ||
                    (Build.VERSION.SDK_INT >= 29 && incoming.getIdentifier() != null)) return null;

            String target = incoming.getPackage();
            if (target != null && !ownPackage.equals(target)) return null;
            ComponentName component = incoming.getComponent();
            if (component != null && (!ownPackage.equals(component.getPackageName()) ||
                    !ENTRY.equals(component.getClassName()))) return null;

            Set<String> categories = incoming.getCategories();
            if (categories != null) {
                if (categories.size() > 2) return null;
                for (String category : categories) {
                    if (!Intent.CATEGORY_BROWSABLE.equals(category) &&
                            !Intent.CATEGORY_DEFAULT.equals(category)) return null;
                }
            }
            // Presence only. No Bundle lookups, unmarshalling of values or forwarding.
            if (incoming.getExtras() != null) return null;

            Uri data = incoming.getData();
            if (data == null) return null;
            String raw = data.toString();
            if (raw.length() > RouteGate.MAX_URL || !raw.startsWith("https://") ||
                    !raw.equals(incoming.getDataString())) return null;

            // Require agreement with the Android parser and the strict transport parser.
            // A normalized destination must never silently differ from the presented link.
            URI checked = RouteGate.absolute(raw);
            if (!raw.equals(checked.toASCIIString()) || !data.isHierarchical() ||
                    !"https".equals(data.getScheme()) ||
                    data.getEncodedUserInfo() != null || data.getPort() != -1 ||
                    data.getEncodedFragment() != null ||
                    !checked.getHost().equals(data.getHost()) ||
                    !checked.getRawAuthority().equals(data.getEncodedAuthority()) ||
                    !Objects.equals(checked.getRawPath(), data.getEncodedPath()) ||
                    !Objects.equals(checked.getRawQuery(), data.getEncodedQuery())) return null;
            return new ExternalNavigation(checked);
        } catch (IOException | RuntimeException malformed) {
            return null;
        }
    }

    /** Call once from a local confirmation UI. Cancellation and supersession must pass false. */
    synchronized RouteGate.Approved approve(boolean explicitLocalChoice) {
        if (consumed) return null;
        consumed = true;
        if (!explicitLocalChoice) return null;
        try {
            RouteGate.Approved route = RouteGate.approveUrl(address);
            if (!address.equals(route.url.toASCIIString()) || !origin.equals(route.origin)) return null;
            return route;
        } catch (IOException | RuntimeException invalid) {
            return null;
        }
    }
}
