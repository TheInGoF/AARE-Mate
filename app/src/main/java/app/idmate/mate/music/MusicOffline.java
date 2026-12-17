// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.music;

import static app.idmate.mate.music.MusicService.QUEUE_MAX;
import static app.idmate.mate.music.MusicService.scopeOfMix;

import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import androidx.media3.session.LibraryResult;
import androidx.media3.session.MediaLibraryService.LibraryParams;
import androidx.media3.session.MediaSession;
import app.idmate.mate.core.AppNetwork;
import com.google.common.collect.ImmutableList;
import java.util.ArrayList;
import java.util.List;

/** Abonnierte Listen ohne Netz (Offline): ihre Eintraege und Warteschlangen aus den geladenen Titeln. */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
final class MusicOffline {
    private MusicOffline() { }

    /** Netz mit Internet (geprueft vom System)? Ohne spielen abonnierte Listen nur ihre geladenen Titel. */
    private static boolean online(MusicService s) {
        try {
            android.net.ConnectivityManager cm = s.getSystemService(android.net.ConnectivityManager.class);
            android.net.NetworkCapabilities nc = AppNetwork.capabilities(cm);
            return nc != null && nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Die Titel einer abonnierten Liste, ohne Netz nur die geladenen: { Index in der Liste, Titel }. Null = nicht offline. */
    static List<Object[]> tracks(MusicService s, String key) {
        List<Plex.Item> l = Offline.list(s, key);
        if (l == null) return null;
        boolean net = online(s);
        List<Object[]> out = new ArrayList<>();
        for (int i = 0; i < l.size(); i++)
            if (net || Offline.track(s, l.get(i).key) != null) out.add(new Object[] { i, l.get(i) });
        return out;
    }

    static LibraryResult<ImmutableList<MediaItem>> children(MusicService s, String parentId, int page, int size, @Nullable LibraryParams params) {
        if (!parentId.startsWith("pl:")) return null;
        String key = parentId.substring(3);
        List<Object[]> l = tracks(s, key);
        if (l == null) return null;
        Plex plex = Plex.load(s);
        /* wie online: Eintrag 0 ist "Mischen", Eintrag g >= 1 der Titel g - 1 */
        ImmutableList.Builder<MediaItem> out = ImmutableList.builder();
        long from = (long) Math.max(0, page) * size;
        if (from == 0 && l.size() > 1) out.add(s.shuffle(key));
        int first = (int) Math.max(0, from - 1), want = from == 0 ? size - 1 : size;
        for (int i = first; i < Math.min(l.size(), first + want); i++)
            out.add(s.track("tr:" + key + ":" + l.get(i)[0], (Plex.Item) l.get(i)[1], plex, false));
        return LibraryResult.ofItemList(out.build(), params);
    }

    /** Warteschlange aus einer abonnierten Liste ("tr:", "pl:", "sh:"); null, wenn die Liste nicht offline vorliegt. */
    static MediaSession.MediaItemsWithStartPosition queue(MusicService s, String id, long positionMs) {
        if (!(id.startsWith("tr:") || id.startsWith("pl:") || id.startsWith("sh:"))) return null;
        String[] p = id.split(":");
        if (p.length < 2) return null;
        List<Object[]> l = tracks(s, p[1]);
        if (l == null || l.isEmpty()) return null;
        Plex plex = Plex.load(s);
        List<MediaItem> out = new ArrayList<>();
        int start = 0;
        if (id.startsWith("sh:")) {
            /* System L-133: without a net the songs on the tablet, mixed by the same history as online */
            List<MediaItem> picked = new ArrayList<>();
            for (Object[] o : l) picked.add(s.track("tr:" + p[1] + ":" + o[0], (Plex.Item) o[1], plex, true));
            picked = s.mixed(scopeOfMix("sh:" + p[1]), picked);
            out.addAll(picked.subList(0, Math.min(picked.size(), QUEUE_MAX)));
        } else {
            int at = id.startsWith("tr:") && p.length > 2 ? Integer.parseInt(p[2]) : 0;
            /* ganz hinein, wenn sie passt; sonst ab dem angetippten Titel */
            int from = 0;
            for (int i = 0; i < l.size(); i++) if ((int) l.get(i)[0] <= at) start = i;
            if (l.size() > QUEUE_MAX) { from = start; start = 0; }
            for (int i = from; i < Math.min(l.size(), from + QUEUE_MAX); i++)
                out.add(s.track("tr:" + p[1] + ":" + l.get(i)[0], (Plex.Item) l.get(i)[1], plex, true));
        }
        return new MediaSession.MediaItemsWithStartPosition(out, start, positionMs);
    }
}
