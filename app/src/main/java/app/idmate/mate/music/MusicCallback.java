// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.music;

import android.os.Bundle;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.LibraryResult;
import androidx.media3.session.MediaLibraryService;
import androidx.media3.session.MediaLibraryService.LibraryParams;
import androidx.media3.session.MediaLibraryService.MediaLibrarySession;
import androidx.media3.session.MediaSession;
import app.idmate.mate.sound.CarEq;
import app.idmate.mate.speech.VoiceMatch;
import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.common.util.concurrent.MoreExecutors;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import net.prototux.aare.R;

/*
 * Was Android Auto und Mates Oberflaeche von der Musik-App wissen wollen: Wurzel, Kinder, Titel, Suche, die Warteschlange
 * beim Antippen und die eigenen Knoepfe (Mischen, Wiederholen). Vorher die innere Klasse Callback von MusicService
 * (System L-126); sie liest den Dienst ueber [s].
 */
final class MusicCallback implements MediaLibrarySession.Callback {
    private final MusicService s;

    MusicCallback(MusicService s) {
        this.s = s;
    }

    @NonNull
    @Override
    public ListenableFuture<LibraryResult<MediaItem>> onGetLibraryRoot(@NonNull MediaLibrarySession session,
            @NonNull MediaSession.ControllerInfo browser, @Nullable LibraryParams params) {
        return Futures.immediateFuture(LibraryResult.ofItem(MusicService.folder(MusicService.ROOT, s.getString(R.string.music_name), null, null), params));
    }

    @NonNull
    @Override
    public ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> onGetChildren(@NonNull MediaLibrarySession session,
            @NonNull MediaSession.ControllerInfo browser, @NonNull String parentId, int page, int pageSize,
            @Nullable LibraryParams params) {
        return s.mIo.submit(() -> {
            int size0 = pageSize <= 0 || pageSize > MusicService.PAGE_MAX ? MusicService.PAGE_MAX : pageSize;
            /* eine abonnierte Liste immer vom Geraet: gleiche Reihenfolge wie beim Abspielen, auch ohne Netz */
            LibraryResult<ImmutableList<MediaItem>> off = MusicOffline.children(s, parentId, page, size0, params);
            if (off != null) return off;
            try {
                Plex plex = s.plex();
                ImmutableList.Builder<MediaItem> out = ImmutableList.builder();
                int size = size0;
                int from0 = (int) Math.min(Integer.MAX_VALUE, (long) Math.max(0, page) * size);
                if (MusicService.ROOT.equals(parentId)) {
                    /* Vier Wege in die Sammlung; die Oberflaeche zeigt sie als Reiter */
                    out.add(MusicService.section(MusicService.LISTS, s.getString(R.string.music_tab_playlists)));
                    out.add(MusicService.section(MusicService.ARTISTS, s.getString(R.string.music_tab_artists)));
                    out.add(MusicService.section(MusicService.ALBUMS, s.getString(R.string.music_tab_albums)));
                    /* hoechstens vier Reiter (Android Auto): die Genres stehen unter "Fuer dich" (L-105) */
                    out.add(MusicService.section(MusicService.FOR_YOU, s.getString(R.string.music_tab_for_you)));
                } else if (MusicService.FOR_YOU.equals(parentId)) {
                    /* L-105: was Plex ueber das Hoeren weiss, aehnliche Titel und Stimmungen */
                    out.add(s.shuffleOf("rd:now", R.string.music_radio_now_hint));
                    for (String k : new String[] { Plex.TOP, Plex.RECENT, Plex.FORGOTTEN, Plex.FAVORITES })
                        out.add(MusicService.section("st:" + k, s.getString(s.statTitle(k))));
                    out.add(MusicService.section(MusicService.MOODS_ID, s.getString(R.string.music_moods)));
                    out.add(MusicService.section(MusicService.GENRES, s.getString(R.string.music_tab_genres)));
                } else if (parentId.startsWith("st:")) {
                    String kind = parentId.substring(3);
                    List<Plex.Item> l = s.stat(plex, kind, from0 == 0);
                    if (from0 == 0 && l.size() > 1) out.add(s.shuffleOf("ss:" + kind, R.string.music_shuffle_hint));
                    int first = Math.max(0, from0 == 0 ? 0 : from0 - 1), want = from0 == 0 ? size - 1 : size;
                    for (int i = first; i < Math.min(l.size(), first + want); i++) out.add(s.track("sk:" + kind + ":" + i, l.get(i), plex, false));
                    return LibraryResult.ofItemList(out.build(), params);
                } else if (MusicService.MOODS_ID.equals(parentId)) {
                    for (Plex.Item m : plex.moods()) out.add(s.shuffleOf("sm:" + m.key, R.string.music_shuffle_mood, m.title));
                } else if (MusicService.GENRES.equals(parentId)) {
                    for (Plex.Item g : plex.genres()) out.add(MusicService.section("ge:" + g.key, g.title));
                } else if (parentId.startsWith("ge:")) {
                    /* Ein Genre: gemischt durch alle seine Titel, darunter die Alben */
                    String key = parentId.substring(3);
                    List<Plex.Item> albums = plex.genreAlbums(key, from0, size);
                    if (from0 == 0 && !albums.isEmpty()) out.add(s.shuffleOf("sg:" + key, R.string.music_shuffle_genre));
                    for (Plex.Item a : albums)
                        out.add(MusicService.folder("al:" + a.key, a.title, a.album, a.thumb == null ? null : plex.art(a.thumb, MusicService.ART_PX)));
                    return LibraryResult.ofItemList(out.build(), params);
                } else if (parentId.startsWith("aa:")) {
                    /* Alle Titel eines Kuenstlers nach dem Alphabet */
                    String key = parentId.substring(3);
                    List<Plex.Item> tracks = plex.artistTracksByTitle(key, from0, size);
                    for (int i = 0; i < tracks.size(); i++) out.add(s.track("an:" + key + ":" + (from0 + i), tracks.get(i), plex, false));
                    return LibraryResult.ofItemList(out.build(), params);
                } else if (MusicService.ARTISTS.equals(parentId)) {
                    for (Plex.Item a : plex.artists(from0, size))
                        out.add(MusicService.folder("ar:" + a.key, a.title, null, a.thumb == null ? null : plex.art(a.thumb, MusicService.ART_PX)));
                    return LibraryResult.ofItemList(out.build(), params);
                } else if (MusicService.ALBUMS.equals(parentId)) {
                    for (Plex.Item a : plex.albums(from0, size))
                        out.add(MusicService.folder("al:" + a.key, a.title, a.album, a.thumb == null ? null : plex.art(a.thumb, MusicService.ART_PX)));
                    return LibraryResult.ofItemList(out.build(), params);
                } else if (parentId.startsWith("ar:")) {
                    /* Ein Kuenstler: alles von ihm gemischt, darunter seine Alben */
                    String key = parentId.substring(3);
                    List<Plex.Item> albums = plex.albumsOf(key);
                    if (!albums.isEmpty()) {
                        out.add(s.shuffleOf("sa:" + key, R.string.music_shuffle_artist));
                        out.add(s.shuffleOf("ra:" + key, R.string.music_radio_artist_hint));
                        out.add(MusicService.section("aa:" + key, s.getString(R.string.music_all_tracks)));
                    }
                    for (Plex.Item a : albums)
                        out.add(MusicService.folder("al:" + a.key, a.title, a.year > 0 ? String.valueOf(a.year) : null, a.thumb == null ? null : plex.art(a.thumb, MusicService.ART_PX)));
                } else if (parentId.startsWith("al:")) {
                    String key = parentId.substring(3);
                    List<Plex.Item> tracks = plex.albumTracks(key);
                    for (int i = 0; i < tracks.size(); i++) out.add(s.track("at:" + key + ":" + i, tracks.get(i), plex, false));
                } else if (MusicService.LISTS.equals(parentId)) {
                    for (Plex.Item p : plex.playlists())
                        out.add(MusicService.folder("pl:" + p.key, p.title, s.getResources().getQuantityString(R.plurals.music_tracks, p.count, p.count),
                                p.thumb == null ? null : plex.art(p.thumb, MusicService.ART_PX)));
                } else if (parentId.startsWith("pl:")) {
                    /* Nur die verlangte Seite vom Server holen. Eintrag 0 ist die zufaellige Wiedergabe,
                       Eintrag g >= 1 der Titel g - 1 der Liste. */
                    String key = parentId.substring(3);
                    long from = (long) Math.max(0, page) * size;
                    int first = (int) Math.max(0, from - 1), want = from == 0 ? size - 1 : size;
                    List<Plex.Item> tracks = plex.tracks(key, first, want);
                    if (from == 0 && tracks.size() > 1) out.add(s.shuffle(key));
                    for (int i = 0; i < tracks.size(); i++) out.add(s.track("tr:" + key + ":" + (first + i), tracks.get(i), plex, false));
                    return LibraryResult.ofItemList(out.build(), params);
                }
                return LibraryResult.ofItemList(MusicService.page(out.build(), page, pageSize), params);
            } catch (IOException e) {
                /* ohne Server: wenigstens die abonnierten Listen */
                if (MusicService.LISTS.equals(parentId) && !Offline.lists(s).isEmpty()) {
                    ImmutableList.Builder<MediaItem> out = ImmutableList.builder();
                    for (String key : Offline.lists(s)) {
                        List<Plex.Item> l = Offline.list(s, key);
                        if (l == null) continue;
                        out.add(MusicService.folder("pl:" + key, Offline.title(s, key),
                                s.getResources().getQuantityString(R.plurals.music_offline_sub, l.size(), l.size()), null));
                    }
                    return LibraryResult.ofItemList(MusicService.page(out.build(), page, pageSize), params);
                }
                return s.failed("Liste", e);
            }
        });
    }

    @NonNull
    @Override
    public ListenableFuture<LibraryResult<Void>> onSearch(@NonNull MediaLibrarySession session,
            @NonNull MediaSession.ControllerInfo browser, @NonNull String query, @Nullable LibraryParams params) {
        s.mIo.execute(() -> {
            try {
                List<Plex.Item> found = s.plex().search(query);
                s.mFound = found;
                session.notifySearchResultChanged(browser, query, found.size(), params);
            } catch (IOException e) {
                Log.w(MusicService.TAG, "Suche: " + e.getClass().getSimpleName());
                session.notifySearchResultChanged(browser, query, 0, params);
            }
        });
        return Futures.immediateFuture(LibraryResult.ofVoid(params));
    }

    @NonNull
    @Override
    public ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> onGetSearchResult(@NonNull MediaLibrarySession session,
            @NonNull MediaSession.ControllerInfo browser, @NonNull String query, int page, int pageSize,
            @Nullable LibraryParams params) {
        Plex plex = Plex.load(s);
        ImmutableList.Builder<MediaItem> out = ImmutableList.builder();
        List<Plex.Item> found = s.mFound;
        for (int i = 0; i < found.size(); i++) out.add(s.track("sr:" + i, found.get(i), plex, false));
        return Futures.immediateFuture(LibraryResult.ofItemList(MusicService.page(out.build(), page, pageSize), params));
    }

    /** Wer sich verbindet, darf auch die eigenen Knoepfe benutzen. */
    @NonNull
    @Override
    public MediaSession.ConnectionResult onConnect(@NonNull MediaSession session, @NonNull MediaSession.ControllerInfo controller) {
        return new MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                        .add(MusicService.SHUFFLE).add(MusicService.REPEAT).build())
                .setMediaButtonPreferences(s.buttons()).build();
    }

    @NonNull
    @Override
    public ListenableFuture<androidx.media3.session.SessionResult> onCustomCommand(@NonNull MediaSession session,
            @NonNull MediaSession.ControllerInfo controller, @NonNull androidx.media3.session.SessionCommand command, @NonNull Bundle args) {
        if (MusicService.SHUFFLE.customAction.equals(command.customAction)) {
            s.mPlayer.setShuffleModeEnabled(!s.mPlayer.getShuffleModeEnabled());
            /* kept: after a restart the queue plays mixed again (18.11.2026, "gefuehlt die gleichen 10 Lieder") */
            Plex.prefs(s).edit().putBoolean("shuffle_on", s.mPlayer.getShuffleModeEnabled()).apply();
        } else if (MusicService.REPEAT.customAction.equals(command.customAction)) {
            /* aus -> alles (Album, Liste) -> dieser Titel -> aus */
            int m = s.mPlayer.getRepeatMode();
            s.mPlayer.setRepeatMode(m == androidx.media3.common.Player.REPEAT_MODE_OFF ? androidx.media3.common.Player.REPEAT_MODE_ALL
                    : m == androidx.media3.common.Player.REPEAT_MODE_ALL ? androidx.media3.common.Player.REPEAT_MODE_ONE
                    : androidx.media3.common.Player.REPEAT_MODE_OFF);
        } else {
            return Futures.immediateFuture(new androidx.media3.session.SessionResult(androidx.media3.session.SessionError.ERROR_NOT_SUPPORTED));
        }
        return Futures.immediateFuture(new androidx.media3.session.SessionResult(androidx.media3.session.SessionResult.RESULT_SUCCESS));
    }

    /** Sterne fuer den laufenden Titel: am Server gesetzt (wie in Plex/Plexamp), dann am Titel in der Warteschlange vermerkt. */
    @NonNull
    @Override
    public ListenableFuture<androidx.media3.session.SessionResult> onSetRating(@NonNull MediaSession session,
            @NonNull MediaSession.ControllerInfo controller, @NonNull androidx.media3.common.Rating rating) {
        MediaItem item = s.mPlayer.getCurrentMediaItem();
        int index = s.mPlayer.getCurrentMediaItemIndex();
        Bundle extras = item == null ? null : item.mediaMetadata.extras;
        String key = extras == null ? null : extras.getString(MusicService.EXTRA_KEY);
        if (key == null || !(rating instanceof androidx.media3.common.StarRating))
            return Futures.immediateFuture(new androidx.media3.session.SessionResult(androidx.media3.session.SessionError.ERROR_BAD_VALUE));
        androidx.media3.common.StarRating stars = (androidx.media3.common.StarRating) rating;
        int half = stars.isRated() ? Math.round(stars.getStarRating() * 2) : 0;
        return s.mIo.submit(() -> {
            try {
                s.plex().rate(key, half);
            } catch (IOException e) {
                Log.w(MusicService.TAG, "Bewertung: " + e.getClass().getSimpleName());
                return new androidx.media3.session.SessionResult(androidx.media3.session.SessionError.ERROR_IO);
            }
            s.mMain.post(() -> {
                /* nur, wenn der Titel noch an seinem Platz steht */
                if (index < s.mPlayer.getMediaItemCount() && s.mPlayer.getMediaItemAt(index).mediaId.equals(item.mediaId))
                    s.mPlayer.replaceMediaItem(index, item.buildUpon().setMediaMetadata(item.mediaMetadata.buildUpon()
                            .setUserRating(half > 0 ? new androidx.media3.common.StarRating(5, half / 2f)
                                    : new androidx.media3.common.StarRating(5)).build()).build());
            });
            return new androidx.media3.session.SessionResult(androidx.media3.session.SessionResult.RESULT_SUCCESS);
        });
    }

    /** Einreihen: ein Titel aus einer Liste oder der Suche kommt hinter das, was laeuft. */
    @NonNull
    @Override
    public ListenableFuture<List<MediaItem>> onAddMediaItems(@NonNull MediaSession session,
            @NonNull MediaSession.ControllerInfo controller, @NonNull List<MediaItem> items) {
        return s.mIo.submit(() -> {
            Plex plex = s.plex();
            List<MediaItem> out = new ArrayList<>();
            for (MediaItem item : items) {
                String id = item.mediaId;
                String[] p = id.split(":");
                Plex.Item t = null;
                if (id.startsWith("sr:")) {
                    int i = Integer.parseInt(p[1]);
                    List<Plex.Item> found = s.mFound;
                    if (i >= 0 && i < found.size()) t = found.get(i);
                } else if (id.startsWith("tr:")) {
                    /* abonnierte Liste: vom Geraet, auch ohne Netz */
                    int at = Integer.parseInt(p[2]);
                    List<Object[]> off = MusicOffline.tracks(s, p[1]);
                    if (off != null) for (Object[] o : off) if ((int) o[0] == at) { t = (Plex.Item) o[1]; break; }
                    if (t == null) {
                        List<Plex.Item> one = plex.tracks(p[1], at, 1);
                        if (!one.isEmpty()) t = one.get(0);
                    }
                } else if (id.startsWith("at:")) {
                    List<Plex.Item> all = plex.albumTracks(p[1]);
                    int i = Integer.parseInt(p[2]);
                    if (i >= 0 && i < all.size()) t = all.get(i);
                } else if (id.startsWith("ak:")) {
                    List<Plex.Item> one = plex.artistTracks(p[1], Integer.parseInt(p[2]), 1);
                    if (!one.isEmpty()) t = one.get(0);
                } else if (id.startsWith("an:")) {
                    List<Plex.Item> one = plex.artistTracksByTitle(p[1], Integer.parseInt(p[2]), 1);
                    if (!one.isEmpty()) t = one.get(0);
                } else if (id.startsWith("sk:")) {
                    List<Plex.Item> l = s.stat(plex, p[1], false);
                    int i = Integer.parseInt(p[2]);
                    if (i >= 0 && i < l.size()) t = l.get(i);
                } else if (id.startsWith("rk:") || id.startsWith("gk:")) {
                    t = plex.track(p[1]);
                }
                if (t != null) out.add(s.track(id, t, plex, true));
            }
            return out;
        });
    }

    /** Ein angetippter Titel wird zur ganzen Liste ab dieser Stelle. */
    @NonNull
    @Override
    public ListenableFuture<MediaSession.MediaItemsWithStartPosition> onSetMediaItems(@NonNull MediaSession session,
            @NonNull MediaSession.ControllerInfo controller, @NonNull List<MediaItem> items, int startIndex, long startPositionMs) {
        String first = items.isEmpty() ? "" : items.get(0).mediaId;
        /* a mix ("Mischen" of a list, an artist, a genre) is remembered as such, so a restart mixes anew */
        boolean mix = first.startsWith("sh:") || first.startsWith("sa:") || first.startsWith("sg:") || first.startsWith("ss:") || first.startsWith("sm:");
        s.mRadio = first.startsWith("rd:") || first.startsWith("ra:");
        android.content.SharedPreferences.Editor e = Plex.prefs(s).edit();
        if (mix) e.putString("last_mix", first); else e.remove("last_mix");
        e.apply();
        return s.mIo.submit(() -> {
            MediaSession.MediaItemsWithStartPosition q = resolve(first, C.TIME_UNSET);
            if (!q.mediaItems.isEmpty()) heard(first, q.mediaItems.get(0));
            return q;
        });
    }

    /**
     * System L-147 V3: a list or an album was started - kept among those heard last (MusicRecent), under the name it was
     * shown with; an album not shown lately by the name its titles carry, a list kept on the device by its own.
     */
    private void heard(String id, MediaItem first) {
        String list = MusicRecent.listIdOf(id);
        if (list == null) return;
        String title = MusicService.titleOf(list);
        if (title == null && list.startsWith("al:") && first.mediaMetadata.albumTitle != null) title = first.mediaMetadata.albumTitle.toString();
        if (title == null && list.startsWith("pl:")) title = Offline.title(s, list.substring(3));
        MusicRecent.played(s, list, title);
    }

    /** "Weiter" ohne Warteschlange (nach einem Neustart): dort fortsetzen, wo zuletzt gespielt wurde. */
    @NonNull
    @Override
    public ListenableFuture<MediaSession.MediaItemsWithStartPosition> onPlaybackResumption(@NonNull MediaSession session,
            @NonNull MediaSession.ControllerInfo controller) {
        android.content.SharedPreferences p = Plex.prefs(s);
        String id = p.getString("last_id", null);
        long pos = p.getLong("last_pos", 0);
        String mix = p.getString("last_mix", null);
        if (id == null) return Futures.immediateFailedFuture(new UnsupportedOperationException("noch nichts gespielt"));
        /* 18.11.2026 ("Trotz Versuch, dass er einen richtigen Zufallsmodus verwendet, startet er gefuehlt mit den
           gleichen 10 Liedern"): a mix was rebuilt from its last title - the list from there in its own order, so
           always the same ones followed. Now the last title goes on where it stopped and a fresh mix follows it. */
        if (mix == null) return s.mIo.submit(() -> resolve(id, pos));
        return s.mIo.submit(() -> {
            MediaSession.MediaItemsWithStartPosition last = resolve(id, pos);
            MediaSession.MediaItemsWithStartPosition fresh = resolve(mix, C.TIME_UNSET);
            List<MediaItem> out = new ArrayList<>();
            if (!last.mediaItems.isEmpty()) out.add(last.mediaItems.get(Math.max(0, Math.min(last.mediaItems.size() - 1, last.startIndex))));
            String lastId = out.isEmpty() ? "" : out.get(0).mediaId;
            for (MediaItem m : fresh.mediaItems) if (!m.mediaId.equals(lastId)) out.add(m);
            return new MediaSession.MediaItemsWithStartPosition(out, 0, pos);
        });
    }

    /** Aus der Kennung eines Eintrags die Warteschlange bauen: die Liste, das Album, die Mischung dahinter. */
    MediaSession.MediaItemsWithStartPosition resolve(String id, long positionMs) throws IOException {
        MediaSession.MediaItemsWithStartPosition off = MusicOffline.queue(s, id, positionMs);
        if (off != null) return off;
        {
            Plex plex = s.plex();
            List<MediaItem> out = new ArrayList<>();
            int start = 0;
            if (id.startsWith("tr:")) {
                /* Passt die Liste ganz in die Warteschlange, kommt sie ganz hinein und beginnt beim angetippten Titel -
                   so mischt und wiederholt "Mischen"/"Wiederholen" die ganze Liste. Sonst ab dem Titel, hoechstens QUEUE_MAX. */
                String[] p = id.split(":");
                int at = Math.max(0, Integer.parseInt(p[2]));
                int from = plex.count(p[1]) <= MusicService.QUEUE_MAX ? 0 : at;
                List<Plex.Item> tracks = plex.tracks(p[1], from, MusicService.QUEUE_MAX);
                for (int i = 0; i < tracks.size(); i++) out.add(s.track("tr:" + p[1] + ":" + (from + i), tracks.get(i), plex, true));
                start = Math.max(0, Math.min(tracks.size() - 1, at - from));
            } else if (id.startsWith("at:")) {
                /* ein Album ab dem angetippten Titel */
                String[] p = id.split(":");
                List<Plex.Item> tracks = plex.albumTracks(p[1]);
                for (int i = 0; i < tracks.size(); i++) out.add(s.track("at:" + p[1] + ":" + i, tracks.get(i), plex, true));
                start = Math.max(0, Math.min(tracks.size() - 1, Integer.parseInt(p[2])));
            } else if (id.startsWith("sa:")) {
                /* alles von einem Kuenstler, gemischt (bis SHUFFLE_ALL Titel geladen, QUEUE_MAX gespielt) */
                String key = id.substring(3);
                List<MediaItem> picked = new ArrayList<>();
                for (int at = 0; at < MusicService.SHUFFLE_ALL; at += MusicService.CHUNK) {
                    List<Plex.Item> tracks = plex.artistTracks(key, at, MusicService.CHUNK);
                    for (int i = 0; i < tracks.size(); i++) picked.add(s.track("ak:" + key + ":" + (at + i), tracks.get(i), plex, true));
                    if (tracks.size() < MusicService.CHUNK) break;
                }
                picked = s.mixed(MusicService.scopeOfMix(id), picked);
                out.addAll(picked.subList(0, Math.min(picked.size(), MusicService.QUEUE_MAX)));
            } else if (id.startsWith("an:")) {
                /* aus "Alle Titel" eines Kuenstlers: ab dem angetippten weiter nach dem Alphabet */
                String[] p = id.split(":");
                int at = Math.max(0, Integer.parseInt(p[2]));
                List<Plex.Item> tracks = plex.artistTracksByTitle(p[1], at, MusicService.QUEUE_MAX);
                for (int i = 0; i < tracks.size(); i++) out.add(s.track("an:" + p[1] + ":" + (at + i), tracks.get(i), plex, true));
            } else if (id.startsWith("sg:")) {
                /* ein Genre, vom Server gemischt; die Titel behalten die Kennung ihres Albums nicht - sie spielen als Mischung */
                String key = id.substring(3);
                List<Plex.Item> tracks = plex.genreShuffle(key, MusicService.QUEUE_MAX);
                List<MediaItem> picked = new ArrayList<>();
                for (int i = 0; i < tracks.size(); i++) picked.add(s.track("gk:" + tracks.get(i).key, tracks.get(i), plex, true));
                out.addAll(s.mixed(MusicService.scopeOfMix(id), picked));
            } else if (id.startsWith("ak:")) {
                /* ein Titel aus der Mischung eines Kuenstlers (nach einem Neustart): ab dort durch seine Titel */
                String[] p = id.split(":");
                int at = Math.max(0, Integer.parseInt(p[2]));
                List<Plex.Item> tracks = plex.artistTracks(p[1], at, MusicService.QUEUE_MAX);
                for (int i = 0; i < tracks.size(); i++) out.add(s.track("ak:" + p[1] + ":" + (at + i), tracks.get(i), plex, true));
            } else if (id.startsWith("sh:")) {
                /* Jedes Mal neu gezogen (Zufallsgenerator des Systems), ueber die GANZE Liste:
                   - bis SHUFFLE_ALL Titel: alle laden und nach dem Gehoerten mischen (MusicMix);
                   - darueber: zufaellig gewaehlte Stuecke aus der ganzen Liste, zusammen QUEUE_MAX Titel, gemischt.
                     Die ganze Sammlung wird nie geladen. */
                String key = id.substring(3);
                java.security.SecureRandom rnd = new java.security.SecureRandom();
                int n = plex.count(key);
                List<MediaItem> picked = new ArrayList<>();
                if (n <= MusicService.SHUFFLE_ALL) {
                    for (int at = 0; at < n; at += MusicService.CHUNK) {
                        List<Plex.Item> tracks = plex.tracks(key, at, MusicService.CHUNK);
                        for (int i = 0; i < tracks.size(); i++) picked.add(s.track("tr:" + key + ":" + (at + i), tracks.get(i), plex, true));
                        if (tracks.isEmpty()) break;
                    }
                } else {
                    List<Integer> pieces = new ArrayList<>();
                    for (int at = 0; at < n; at += MusicService.PIECE) pieces.add(at);
                    java.util.Collections.shuffle(pieces, rnd);
                    for (int k = 0; k < pieces.size() && picked.size() < MusicService.QUEUE_MAX; k++) {
                        int at = pieces.get(k);
                        List<Plex.Item> tracks = plex.tracks(key, at, MusicService.PIECE);
                        for (int i = 0; i < tracks.size(); i++) picked.add(s.track("tr:" + key + ":" + (at + i), tracks.get(i), plex, true));
                    }
                }
                /* System L-133: drawn anew by what was heard (MusicMix); of a list too long to load whole, the sample */
                out.addAll(s.mixed(MusicService.scopeOfMix(id), picked));
            } else if (id.startsWith("sk:")) {
                /* eine Statistik-Liste ab dem angetippten Titel */
                String[] p = id.split(":");
                List<Plex.Item> l = s.stat(plex, p[1], false);
                for (int i = 0; i < l.size(); i++) out.add(s.track("sk:" + p[1] + ":" + i, l.get(i), plex, true));
                start = Math.max(0, Math.min(l.size() - 1, Integer.parseInt(p[2])));
            } else if (id.startsWith("ss:")) {
                List<Plex.Item> l = s.stat(plex, id.substring(3), true);
                List<MediaItem> picked = new ArrayList<>();
                for (Plex.Item t : l) picked.add(s.track("rk:" + t.key, t, plex, true));
                out.addAll(s.mixed(MusicService.scopeOfMix(id), picked));
            } else if (id.startsWith("sm:")) {
                List<MediaItem> picked = new ArrayList<>();
                for (Plex.Item t : plex.moodTracks(id.substring(3), MusicService.QUEUE_MAX)) picked.add(s.track("rk:" + t.key, t, plex, true));
                out.addAll(s.mixed(MusicService.scopeOfMix(id), picked));
            } else if (id.startsWith("rd:")) {
                /* Radio zum laufenden Titel (oder zum zuletzt gespielten) */
                String[] k = new String[1];
                java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
                s.mMain.post(() -> { k[0] = MusicService.keyOf(s.mPlayer.getCurrentMediaItem()); done.countDown(); });
                try { done.await(2, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
                Plex.Item seed = k[0] == null ? null : plex.track(k[0]);
                if (seed != null) { List<Plex.Item> seeds = new ArrayList<>(); seeds.add(seed); out.addAll(s.radio(plex, seeds)); }
            } else if (id.startsWith("ra:")) {
                /* Radio zu einem Kuenstler: drei seiner Titel und was ihnen klanglich aehnelt */
                List<Plex.Item> his = new ArrayList<>(plex.artistTracks(id.substring(3), 0, 200));
                java.util.Collections.shuffle(his, new java.security.SecureRandom());
                out.addAll(s.radio(plex, his.subList(0, Math.min(3, his.size()))));
            } else if (id.startsWith("rk:") || id.startsWith("gk:")) {
                Plex.Item t = plex.track(id.substring(3));
                if (t != null) out.add(s.track(id, t, plex, true));
            } else if (id.startsWith("pl:")) {
                String key = id.substring(3);
                List<Plex.Item> tracks = plex.tracks(key, 0, MusicService.QUEUE_MAX);
                for (int i = 0; i < tracks.size(); i++) out.add(s.track("tr:" + key + ":" + i, tracks.get(i), plex, true));
            } else if (id.startsWith("sr:")) {
                List<Plex.Item> found = s.mFound;
                for (int i = 0; i < found.size(); i++) out.add(s.track("sr:" + i, found.get(i), plex, true));
                start = Math.max(0, Math.min(found.size() - 1, Integer.parseInt(id.substring(3))));
            }
            return new MediaSession.MediaItemsWithStartPosition(out, start, positionMs);
        }
    }
}
