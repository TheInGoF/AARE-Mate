// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.music;

import static app.idmate.mate.music.MusicService.QUEUE_MAX;
import static app.idmate.mate.music.MusicService.TAG;
import static app.idmate.mate.music.MusicService.keyOf;

import android.util.Log;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.session.MediaSession;
import app.idmate.mate.speech.VoiceMatch;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import net.prototux.aare.R;

/**
 * Sprachwunsch (O56): erkannter Text -> Kuenstler oder Album der eigenen Sammlung (Abgleich nach Schreibweise und Klang,
 * VoiceMatch) -> spielt es: ein Album von vorn, einen Kuenstler gemischt. Dazu Statistik, Aehnliches und Stimmungen (L-105)
 * und einzelne Titel. Laeuft auf dem Arbeitsfaden der Musik ([MusicService.mIo]).
 */
final class MusicVoice {
    private final MusicService s;
    /** Wortschatz fuer Sprachwuensche: Kuenstler und Alben der Sammlung, einige Stunden gemerkt. */
    private List<VoiceMatch.Name> mVocab;
    private long mVocabAt;

    MusicVoice(MusicService service) { s = service; }

    /** Den Wunsch [text] erfuellen; [done] bekommt auf dem Hauptfaden, was gespielt wird, oder null. */
    void wish(String text, java.util.function.Consumer<String> done) {
        s.mIo.execute(() -> {
            String said = null;
            try {
                Plex plex = s.plex();
                long now = System.currentTimeMillis();
                if (mVocab == null || now - mVocabAt > 6 * 3600_000L) {
                    List<VoiceMatch.Name> v = new ArrayList<>();
                    for (Plex.Item a : plex.artists(0, 20000))
                        v.add(new VoiceMatch.Name(VoiceMatch.Kind.ARTIST, a.key, a.title, ""));
                    for (Plex.Item a : plex.albums(0, 50000))
                        v.add(new VoiceMatch.Name(VoiceMatch.Kind.ALBUM, a.key, a.title,
                                a.album != null && !a.album.isEmpty() ? a.album : (a.artist == null ? "" : a.artist)));  /* beim Album: parentTitle = Kuenstler */
                    for (Plex.Item a : plex.playlists())
                        v.add(new VoiceMatch.Name(VoiceMatch.Kind.PLAYLIST, a.key, a.title, ""));
                    mVocab = v;
                    mVocabAt = now;
                    Log.i(TAG, "Wortschatz fuer Sprachwuensche: " + v.size() + " Namen");
                }
                /* L-105: Lieblingslieder, Meistgespieltes, "was Aehnliches", eine Stimmung */
                Object[] special = special(text, plex);
                if (special != null) {
                    @SuppressWarnings("unchecked") List<MediaItem> items = (List<MediaItem>) special[0];
                    boolean radio = (Boolean) special[2];
                    final String said0 = (String) special[1];
                    final long after = 1500 + 70L * said0.length();
                    s.mMain.post(() -> {
                        s.mRadio = radio;
                        if (radio) {
                            /* das Laufende bleibt, das Aehnliche kommt dahinter */
                            int at = s.mPlayer.getCurrentMediaItemIndex() + 1;
                            s.mPlayer.removeMediaItems(at, s.mPlayer.getMediaItemCount());
                            s.mPlayer.addMediaItems(items);
                        } else {
                            s.mPlayer.pause();
                            s.mPlayer.setMediaItems(items, 0, C.TIME_UNSET);
                            s.mPlayer.prepare();
                        }
                    });
                    if (!radio) s.mMain.postDelayed(() -> s.mPlayer.play(), after);
                    final String r0 = said0;
                    s.mMain.post(() -> done.accept(r0));
                    return;
                }
                s.mMain.post(() -> s.mRadio = false);
                VoiceMatch.Hit hit = VoiceMatch.INSTANCE.pick(text, mVocab);
                Log.i(TAG, "Sprachwunsch \"" + text + "\" -> " + hit);
                if (hit != null) {
                    VoiceMatch.Name n = hit.getName();
                    boolean album = n.getKind() == VoiceMatch.Kind.ALBUM;
                    boolean list = n.getKind() == VoiceMatch.Kind.PLAYLIST;
                    MediaSession.MediaItemsWithStartPosition q = s.mCallback.resolve(
                            list ? "pl:" + n.getKey() : album ? "at:" + n.getKey() + ":0" : "sa:" + n.getKey(), C.TIME_UNSET);
                    if (!q.mediaItems.isEmpty()) {
                        /* System L-147 V3: a list or an album wished for is one heard last as well */
                        if (list || album) MusicRecent.played(s, (list ? "pl:" : "al:") + n.getKey(), n.getName());
                        said = album && !n.getArtist().isEmpty() ? s.getString(R.string.music_voice_by, n.getName(), n.getArtist()) : n.getName();
                        /* erst ansagen, dann spielen: vorbereitet wird sofort, gestartet, wenn "Spiele ..." gesprochen ist */
                        final long after = 1500 + 70L * said.length();
                        s.mMain.post(() -> {
                            s.mPlayer.pause();
                            s.mPlayer.setMediaItems(q.mediaItems, q.startIndex, q.startPositionMs);
                            s.mPlayer.prepare();
                        });
                        s.mMain.postDelayed(() -> s.mPlayer.play(), after);
                    }
                }
                if (hit == null) {
                    /* kein Kuenstler, Album oder Liste: ein bestimmter Titel? Plex sucht ihn selbst (nicht alle Titel im Speicher) */
                    String q = VoiceMatch.INSTANCE.query(text);
                    List<Plex.Item> tracks = new ArrayList<>();
                    if (q.length() >= 3) {
                        /* nur wirklich aehnliche Titel: lose Treffer ("Vic O") nehmen sonst dem zweiten Erkennungsversuch den Platz */
                        for (Plex.Item t : plex.searchTracks(q))
                            if (VoiceMatch.INSTANCE.similarity(q, t.title) >= 0.6) tracks.add(t);
                    }
                    if (tracks.isEmpty()) {
                        /* die Erkennung trifft ein Wort oft nicht ("he Thomas"): mit dem laengsten Wort suchen und den
                           aehnlichsten Titel nehmen */
                        String longest = "";
                        for (String w : q.split(" ")) if (w.length() > longest.length()) longest = w;
                        if (longest.length() >= 4) {
                            List<Plex.Item> some = plex.searchTracks(longest);
                            Plex.Item best = null; double bestScore = 0.6;
                            for (Plex.Item t : some) {
                                double sc = VoiceMatch.INSTANCE.similarity(q, t.title);
                                if (sc > bestScore) { bestScore = sc; best = t; }
                            }
                            if (best != null) { tracks = new ArrayList<>(); tracks.add(best); }
                        }
                    }
                    Log.i(TAG, "Titelsuche \"" + q + "\" -> " + tracks.size());
                    if (!tracks.isEmpty()) {
                        /* eigene Kennungen ("vr:"): die Treffer einer Suche am Bildschirm ("sr:", mFound) bleiben, wie sie sind */
                        List<MediaItem> items = new ArrayList<>();
                        for (int i = 0; i < tracks.size(); i++) items.add(s.track("vr:" + i, tracks.get(i), plex, true));
                        MediaSession.MediaItemsWithStartPosition qq = new MediaSession.MediaItemsWithStartPosition(items, 0, C.TIME_UNSET);
                        Plex.Item t = tracks.get(0);
                        said = t.artist != null && !t.artist.isEmpty() ? s.getString(R.string.music_voice_by, t.title, t.artist) : t.title;
                        final long after = 1500 + 70L * said.length();
                        s.mMain.post(() -> { s.mPlayer.pause(); s.mPlayer.setMediaItems(qq.mediaItems, qq.startIndex, qq.startPositionMs); s.mPlayer.prepare(); });
                        s.mMain.postDelayed(() -> s.mPlayer.play(), after);
                    }
                }
            } catch (IOException e) {
                Log.w(TAG, "Sprachwunsch: " + e.getClass().getSimpleName());
            }
            final String r = said;
            s.mMain.post(() -> done.accept(r));
        });
    }

    /** Woerter fuer Stimmungen (Plex fuehrt sie englisch) und Statistik-Wuensche per Sprache. */
    private static final String[][] MOODS = {
            { "ruhig", "calm", "mellow", "peaceful", "relaxed", "soothing" },
            { "entspannt", "relaxed", "laid-back", "calm", "mellow" },
            { "chill", "relaxed", "laid-back", "mellow" },
            { "energ", "energetic", "rousing", "driving", "aggressive" },
            { "power", "energetic", "aggressive", "rousing" },
            { "fetzig", "energetic", "rousing", "fiery" },
            { "rock", "rousing", "aggressive", "energetic" },
            { "froeh", "happy", "cheerful", "upbeat", "playful" },
            { "fröh", "happy", "cheerful", "upbeat", "playful" },
            { "gute laune", "happy", "cheerful", "upbeat" },
            { "lustig", "happy", "playful", "humorous" },
            { "traurig", "sad", "melancholy", "bittersweet" },
            { "melanchol", "melancholy", "sad", "brooding" },
            { "romant", "romantic", "sensual", "tender" },
            { "party", "party", "celebratory", "upbeat" },
    };

    /** Ein Sprachwunsch nach Statistik, Aehnlichem oder einer Stimmung; die Warteschlange und das Gesagte, sonst null. */
    @Nullable
    private Object[] special(String text, Plex plex) throws IOException {
        String t = text.toLowerCase(java.util.Locale.GERMAN);
        String kind = t.contains("liebling") || t.contains("favorit") ? Plex.FAVORITES
                : t.contains("meistgespielt") || t.contains("meist gespielt") || t.contains("am meisten") || t.contains("am häufigsten") ? Plex.TOP
                : t.contains("lange nicht") ? Plex.FORGOTTEN
                : t.contains("zuletzt") ? Plex.RECENT : null;
        if (kind != null) {
            List<Plex.Item> l = new ArrayList<>(s.stat(plex, kind, true));
            if (l.isEmpty()) return null;
            List<MediaItem> out = new ArrayList<>();
            for (int i = 0; i < l.size(); i++) out.add(s.track("rk:" + l.get(i).key, l.get(i), plex, true));
            return new Object[] { s.mixed("ss:" + kind, out), s.getString(s.statTitle(kind)), false };
        }
        if (t.contains("ähnlich") || t.contains("aehnlich") || t.contains("mehr davon") || t.contains("so was") || t.contains("sowas") || t.contains("radio")) {
            String[] k = new String[1];
            java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
            s.mMain.post(() -> { k[0] = keyOf(s.mPlayer.getCurrentMediaItem()); done.countDown(); });
            try { done.await(2, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
            if (k[0] == null) return null;
            Plex.Item seed = plex.track(k[0]);
            if (seed == null) return null;
            List<Plex.Item> seeds = new ArrayList<>();
            seeds.add(seed);
            List<MediaItem> q = s.radio(plex, seeds);
            if (!q.isEmpty()) q.remove(0);   /* der laufende Titel ist schon zu hoeren */
            return q.isEmpty() ? null : new Object[] { q, s.getString(R.string.music_voice_similar, seed.title), true };
        }
        java.util.Set<String> want = new java.util.LinkedHashSet<>();
        for (String[] m : MOODS) if (t.contains(m[0])) for (int i = 1; i < m.length; i++) want.add(m[i]);
        if (want.isEmpty()) return null;
        java.util.LinkedHashMap<String, Plex.Item> all = new java.util.LinkedHashMap<>();
        List<String> named = new ArrayList<>();
        for (Plex.Item mood : plex.moods()) {
            if (!want.contains(mood.title.toLowerCase(java.util.Locale.ROOT)) || named.size() >= 3) continue;
            named.add(mood.title);
            for (Plex.Item x : plex.moodTracks(mood.key, QUEUE_MAX / 3)) all.putIfAbsent(x.key, x);
        }
        Log.i(TAG, "Stimmung \"" + text + "\" -> " + named + ", " + all.size() + " Titel");
        if (all.isEmpty()) return null;
        List<Plex.Item> l = new ArrayList<>(all.values());
        List<MediaItem> out = new ArrayList<>();
        for (Plex.Item x : l) out.add(s.track("rk:" + x.key, x, plex, true));
        return new Object[] { s.mixed("sm:voice", out), s.getString(R.string.music_voice_mood), false };
    }
}
