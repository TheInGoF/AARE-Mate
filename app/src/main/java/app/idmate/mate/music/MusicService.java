// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
/*
 * Musik in Mate: Musik vom eigenen Plex-Server, als Medien-App fuer Android Auto und AARE (und jede andere
 * Oberflaeche, die Medien-Apps durchsucht). Stufen: Wurzel -> Wiedergabelisten -> Titel.
 * Tippt man einen Titel an, spielt die ganze Liste ab dieser Stelle (nicht nur der eine Titel).
 * Suche: Titel ueber den Suchdienst von Plex.
 *
 * Kennungen: "root", "pl:<ratingKey>" (Liste), "tr:<ratingKey Liste>:<Nummer>" (Titel in seiner Liste),
 * "sr:<Nummer>" (Treffer der letzten Suche), "vr:<Nummer>" (Titel eines Sprachwunschs, nur in der Warteschlange).
 */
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
import androidx.media3.session.MediaSession;
import app.idmate.mate.sound.CarEq;
import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.common.util.concurrent.MoreExecutors;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import net.prototux.aare.R;

public final class MusicService extends MediaLibraryService {
    static final String TAG = "MateMusic";
    /** Kantenlaenge der Bilder, die vom Server geholt werden: reicht fuer die Wiedergabeansicht, klein genug fuer viele Kacheln. */
    static final int ART_PX = 640;
    static final String ROOT = "root";
    static final String EXTRA_KEY = "plex_key";
    /** Eigene Knoepfe der Wiedergabe: Mischen und Wiederholen (aus - alles - dieser Titel). */
    static final androidx.media3.session.SessionCommand SHUFFLE = new androidx.media3.session.SessionCommand("mate.shuffle", Bundle.EMPTY);
    static final androidx.media3.session.SessionCommand REPEAT = new androidx.media3.session.SessionCommand("mate.repeat", Bundle.EMPTY);

    final ListeningExecutorService mIo = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
    List<Plex.Item> mFound = new ArrayList<>();
    ExoPlayer mPlayer;
    /** The queue the round's order was set for (System I-145): its size and first and last title; set once per queue. */
    @Nullable private String mBagFor;
    private MediaLibrarySession mSession;
    MusicCallback mCallback;
    private final MusicVoice mWish = new MusicVoice(this);
    final MusicLevel mLevel = new MusicLevel(this);

    /**
     * System L-147 V3: plays [id] - a list or an album the car screen offers among those heard last ("sh:<key>" a
     * playlist mixed, "at:<key>:0" an album from its start). False when Mate Musik does not run.
     */
    public static boolean playList(String id) {
        MusicService s = sRunning;
        if (s == null) return false;
        s.mIo.execute(() -> {
            try {
                MediaSession.MediaItemsWithStartPosition q = s.mCallback.resolve(id, C.TIME_UNSET);
                if (q.mediaItems.isEmpty()) return;
                s.mMain.post(() -> {
                    s.mRadio = false;
                    /* a mix is remembered as such, as when it is tapped in the lists (onSetMediaItems) */
                    android.content.SharedPreferences.Editor e = Plex.prefs(s).edit();
                    if (id.startsWith("sh:")) e.putString("last_mix", id); else e.remove("last_mix");
                    e.apply();
                    s.mPlayer.setMediaItems(q.mediaItems, q.startIndex, q.startPositionMs);
                    s.mPlayer.prepare();
                    s.mPlayer.play();
                });
            } catch (IOException e) {
                Log.w(TAG, "Liste " + id + ": " + e.getClass().getSimpleName());
            }
        });
        return true;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        mPlayer = new ExoPlayer.Builder(this)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
                .setHandleAudioBecomingNoisy(true)
                .build();
        /* the shuffle switch survives a restart; ExoPlayer draws a new random order each time it is switched on */
        mPlayer.setShuffleModeEnabled(Plex.prefs(this).getBoolean("shuffle_on", false));
        MusicSyncJob.schedule(this);
        mCallback = new MusicCallback(this);
        mSession = new MediaLibrarySession.Builder(this, mPlayer, mCallback).setMediaButtonPreferences(buttons()).build();
        sRunning = this;
        /* System L-105: Bass je Lied gemerkt; Stille am Ende uebersprungen */
        CarEq.INSTANCE.setOnSongShare((k, share) -> {
            MusicStats.bass(this, k, share);
            return kotlin.Unit.INSTANCE;
        });
        mMain.postDelayed(mEndWatch, 1000);
        /* Wo die Wiedergabe steht, wird gemerkt: nach einem Neustart (App, Tablet, neue Fahrt) geht es dort weiter. */
        mPlayer.addListener(new androidx.media3.common.Player.Listener() {
            @Override
            public void onMediaItemTransition(@Nullable MediaItem item, int reason) { remember(); mLevel.level(); song(); radioMore(); }

            /* System L-105: a title played to its end or skipped - told to Plex, counted for the shuffle */
            @Override
            public void onPositionDiscontinuity(@NonNull androidx.media3.common.Player.PositionInfo old,
                    @NonNull androidx.media3.common.Player.PositionInfo now, int reason) {
                String key = keyOf(old.mediaItem);
                if (key == null) return;
                /* System L-133: a song that came (played or skipped) goes into the history its mix is drawn by */
                if (reason == androidx.media3.common.Player.DISCONTINUITY_REASON_AUTO_TRANSITION
                        || (now.mediaItem != null && !now.mediaItem.equals(old.mediaItem))) MusicMix.INSTANCE.heard(MusicService.this, scopeOf(old.mediaItem), key);
                long dur = durationOf(old.mediaItem);
                boolean silentEnd = mSilentSkip;
                mSilentSkip = false;
                if (reason == androidx.media3.common.Player.DISCONTINUITY_REASON_AUTO_TRANSITION || (silentEnd
                        && reason == androidx.media3.common.Player.DISCONTINUITY_REASON_SEEK)) {
                    finished(key, dur);
                } else if (reason == androidx.media3.common.Player.DISCONTINUITY_REASON_SEEK
                        && now.mediaItem != null && !now.mediaItem.equals(old.mediaItem)) {
                    long pos = old.positionMs;
                    if (dur > 0 && pos >= dur * 9 / 10) finished(key, dur);
                    else {
                        if (dur > 0 && pos < dur / 2) MusicStats.INSTANCE.skipped(MusicService.this, key);
                        report(key, "stopped", pos, dur);
                    }
                }
            }

            @Override
            public void onShuffleModeEnabledChanged(boolean on) { mSession.setMediaButtonPreferences(buttons()); mBagFor = null; if (on) bagShuffle(); }

            /* a new queue with the shuffle button on: a mix by what was heard instead of ExoPlayer's plain random order (L-133);
               once per queue - setting the order changes the timeline too */
            @Override
            public void onTimelineChanged(@NonNull androidx.media3.common.Timeline timeline, int reason) {
                if (reason == androidx.media3.common.Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) bagShuffle();
            }

            @Override
            public void onRepeatModeChanged(int mode) { mSession.setMediaButtonPreferences(buttons()); }

            @Override
            public void onIsPlayingChanged(boolean playing) {
                remember();
                MediaItem cur = mPlayer.getCurrentMediaItem();
                String k = keyOf(cur);
                if (k != null) report(k, playing ? "playing" : "paused", mPlayer.getCurrentPosition(), durationOf(cur));
                mMain.removeCallbacks(mKeep);
                if (playing) mMain.postDelayed(mKeep, KEEP_MS);
            }
        });
    }

    /** Die beiden Knoepfe in ihrem jetzigen Zustand: das Zeichen sagt, was eingestellt ist. */
    ImmutableList<androidx.media3.session.CommandButton> buttons() {
        boolean shuffle = mPlayer != null && mPlayer.getShuffleModeEnabled();
        int repeat = mPlayer == null ? androidx.media3.common.Player.REPEAT_MODE_OFF : mPlayer.getRepeatMode();
        return ImmutableList.of(
                new androidx.media3.session.CommandButton.Builder(shuffle ? androidx.media3.session.CommandButton.ICON_SHUFFLE_ON
                        : androidx.media3.session.CommandButton.ICON_SHUFFLE_OFF)
                        .setDisplayName(getString(shuffle ? R.string.music_shuffle_on : R.string.music_shuffle_off))
                        .setSessionCommand(SHUFFLE).build(),
                new androidx.media3.session.CommandButton.Builder(repeat == androidx.media3.common.Player.REPEAT_MODE_ONE
                        ? androidx.media3.session.CommandButton.ICON_REPEAT_ONE : repeat == androidx.media3.common.Player.REPEAT_MODE_ALL
                        ? androidx.media3.session.CommandButton.ICON_REPEAT_ALL : androidx.media3.session.CommandButton.ICON_REPEAT_OFF)
                        .setDisplayName(getString(repeat == androidx.media3.common.Player.REPEAT_MODE_ONE ? R.string.music_repeat_one
                                : repeat == androidx.media3.common.Player.REPEAT_MODE_ALL ? R.string.music_repeat_all : R.string.music_repeat_off))
                        .setSessionCommand(REPEAT).build());
    }

    /** Der laufende Dienst, fuer Sprachwuensche und Stimmen von aussen; null, wenn Mate Musik nicht laeuft. */
    private static volatile MusicService sRunning;

    /**
     * Sprachwunsch an Mate Musik (MusicVoice); [done] bekommt, was gespielt wird, oder null.
     * Falsch, wenn Mate Musik gerade nicht laeuft.
     */
    public static boolean voice(String text, java.util.function.Consumer<String> done) {
        MusicService s = sRunning;
        if (s == null) return false;
        s.mWish.wish(text, done);
        return true;
    }

    /**
     * Eine Stimme spricht (Nachricht wird vorgelesen): die Musik geht auf den eingestellten Anteil (Vorgabe ein Zehntel).
     * Der Player nimmt sich beim Verlust des Ton-Vorrangs selbst auf ein Fuenftel zurueck.
     */
    public static void voice(boolean speaking, int percent) {
        MusicService s = sRunning;
        /* der Player selbst geht auf 20 %; der Rest bis zum gewuenschten Wert kommt von hier (hoechstens 20 %) */
        float rest = Math.max(0f, Math.min(1f, percent / 20f));
        if (s != null) s.mMain.post(() -> s.mLevel.voice(speaking ? rest : 1f));
    }

    @Nullable
    static String keyOf(@Nullable MediaItem item) {
        Bundle x = item == null ? null : item.mediaMetadata.extras;
        return x == null ? null : x.getString(EXTRA_KEY);
    }

    private static final long KEEP_MS = 15_000;
    final android.os.Handler mMain = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable mKeep = new Runnable() {
        @Override
        public void run() {
            remember();
            MediaItem cur = mPlayer.getCurrentMediaItem();
            String k = keyOf(cur);
            if (k != null && mPlayer.isPlaying()) report(k, "playing", mPlayer.getCurrentPosition(), durationOf(cur));
            /* System L-133: half a minute in, a song counts as heard - the one a trip ends in must not open the next mix */
            if (k != null && mPlayer.getCurrentPosition() >= HEARD_MS) MusicMix.INSTANCE.heard(MusicService.this, scopeOf(cur), k);
            mMain.postDelayed(this, KEEP_MS);
        }
    };

    // ── System L-105: Plex besser nutzen ─────────────────────────────────────

    private static final String EXTRA_DUR = "plex_dur";

    private static long durationOf(@Nullable MediaItem item) {
        Bundle x = item == null ? null : item.mediaMetadata.extras;
        return x == null ? 0 : x.getLong(EXTRA_DUR, 0);
    }

    /** Ein Titel lief bis zum Ende: Plex zaehlt ihn als gespielt (ohne Netz spaeter), Mate zaehlt mit. */
    private void finished(String key, long dur) {
        MusicStats.INSTANCE.played(this, key);
        mIo.execute(() -> {
            try {
                Plex plex = plex();
                plex.timeline(key, "stopped", dur, dur);
                Plex.flushPlayed(this, plex);
            } catch (IOException e) {
                MusicStats.INSTANCE.pending(this, key);
            }
        });
    }

    /** Den Abspielstand an Plex melden (wie Plexamp); geht es nicht, bleibt es still. */
    private void report(String key, String state, long pos, long dur) {
        mIo.execute(() -> {
            try {
                plex().timeline(key, state, pos, dur);
            } catch (IOException ignored) {
            }
        });
    }

    /*
     * Stille am Ende (Lautheitsverlauf von Plex): manche Titel enden mit langer Stille (versteckte Stuecke, Ausklang).
     * Ab 6 s Stille geht es beim Beginn der Stille zum naechsten Titel; das zaehlt als zu Ende gespielt.
     */
    private final java.util.Map<String, Long> mQuietFrom = java.util.Collections.synchronizedMap(new java.util.HashMap<>());
    private boolean mSilentSkip;
    private static final float SILENT_DB = -50f;
    private static final long SILENT_MIN_MS = 6000;
    private final Runnable mEndWatch = new Runnable() {
        @Override
        public void run() {
            if (mPlayer == null) return;
            MediaItem cur = mPlayer.getCurrentMediaItem();
            String k = keyOf(cur);
            Long from = k == null ? null : mQuietFrom.get(k);
            if (from != null && from > 0 && mPlayer.isPlaying() && mPlayer.getCurrentPosition() >= from && mPlayer.hasNextMediaItem()) {
                net.prototux.aare.DiagLog.INSTANCE.add("music: " + (durationOf(cur) - from) / 1000 + " s of silence at the end - on to the next title", null, "AUDIO");
                mSilentSkip = true;
                mPlayer.seekToNextMediaItem();
            }
            mMain.postDelayed(this, 1000);
        }
    };

    /** Lautheitsverlauf eines Titels holen und merken, ob er mit langer Stille endet. */
    private void quietEnd(String key, long dur) {
        if (key == null || dur <= 0 || mQuietFrom.containsKey(key)) return;
        mQuietFrom.put(key, 0L);
        mIo.execute(() -> {
            try {
                float[] l = plex().levels(key, 256);
                if (l == null) return;
                int last = l.length - 1;
                while (last >= 0 && l[last] < SILENT_DB) last--;
                long from = (long) ((last + 1) / (double) l.length * dur);
                if (dur - from >= SILENT_MIN_MS && last > l.length / 2) mQuietFrom.put(key, from);
            } catch (IOException ignored) {
                mQuietFrom.remove(key);
            }
        });
    }

    /** Der Bass des laufenden Titels ueber das ganze Lied (Klang im Auto, BassLevel): bekannt oder noch zu messen. */
    private void song() {
        MediaItem cur = mPlayer.getCurrentMediaItem();
        String k = keyOf(cur);
        CarEq.INSTANCE.setSong(k == null ? null : new kotlin.Pair<>(k, MusicStats.bass(this, k)));
        quietEnd(k, durationOf(cur));
    }

    /** Radio (aehnliche Titel): laeuft die Warteschlange aus, kommen Nachbarn des laufenden Titels dazu. */
    boolean mRadio;

    private void radioMore() {
        if (!mRadio || mPlayer == null) return;
        int left = mPlayer.getMediaItemCount() - 1 - mPlayer.getCurrentMediaItemIndex();
        String k = keyOf(mPlayer.getCurrentMediaItem());
        if (left > 3 || k == null) return;
        java.util.Set<String> have = new java.util.HashSet<>();
        for (int i = 0; i < mPlayer.getMediaItemCount(); i++) { String x = keyOf(mPlayer.getMediaItemAt(i)); if (x != null) have.add(x); }
        mIo.execute(() -> {
            try {
                Plex plex = plex();
                List<MediaItem> more = new ArrayList<>();
                for (Plex.Item t : plex.similar(k, 30)) if (have.add(t.key) && more.size() < 15) more.add(track("rk:" + t.key, t, plex, true));
                if (!more.isEmpty()) mMain.post(() -> { if (mRadio) mPlayer.addMediaItems(more); });
            } catch (IOException e) {
                Log.w(TAG, "Radio: " + e.getClass().getSimpleName());
            }
        });
    }

    /** Ein Radio: der Titel [key] und klanglich aehnliche (Plex Pass), danach immer weiter. */
    List<MediaItem> radio(Plex plex, List<Plex.Item> seeds) throws IOException {
        java.util.LinkedHashMap<String, Plex.Item> all = new java.util.LinkedHashMap<>();
        for (Plex.Item s : seeds) {
            all.putIfAbsent(s.key, s);
            for (Plex.Item t : plex.similar(s.key, 20)) all.putIfAbsent(t.key, t);
        }
        List<Plex.Item> l = new ArrayList<>(all.values());
        /* der erste Titel bleibt vorn, der Rest gemischt */
        if (l.size() > 2) java.util.Collections.shuffle(l.subList(1, l.size()), new java.security.SecureRandom());
        List<MediaItem> out = new ArrayList<>();
        for (Plex.Item t : l) out.add(track("rk:" + t.key, t, plex, true));
        return out;
    }

    /** A song playing this long counts as heard, also when the trip ends in it. */
    private static final long HEARD_MS = 30_000;

    private static final String EXTRA_SCOPE = "mate_mix";

    /**
     * [items] as the mix [scope] drawn anew (MusicMix, System L-133): rarer what was heard in it lately, often, or is skipped
     * often (L-105), one artist's songs apart. Each title carries its mix, so what is heard counts for this mix only (L-134).
     */
    List<MediaItem> mixed(String scope, List<MediaItem> items) {
        List<MediaItem> out = new ArrayList<>();
        for (MediaItem m : MusicMix.INSTANCE.order(this, scope, items, MusicService::keyOf, MusicService::artistOf)) {
            Bundle x = m.mediaMetadata.extras == null ? new Bundle() : new Bundle(m.mediaMetadata.extras);
            x.putString(EXTRA_SCOPE, scope);
            out.add(m.buildUpon().setMediaMetadata(m.mediaMetadata.buildUpon().setExtras(x).build()).build());
        }
        return out;
    }

    /** The mix a "Mischen" entry stands for: a list's mix is the same one as the shuffle button on that list. */
    static String scopeOfMix(String id) {
        return id.startsWith("sh:") ? "l:" + id.substring(3) : id;
    }

    /** The mix [item] plays in: the one it was drawn for, with the shuffle button on the one of its queue; null - none. */
    @Nullable
    private String scopeOf(@Nullable MediaItem item) {
        if (item == null) return null;
        Bundle x = item.mediaMetadata.extras;
        String scope = x == null ? null : x.getString(EXTRA_SCOPE);
        if (scope != null || mPlayer == null || mRadio || !mPlayer.getShuffleModeEnabled()) return scope;
        String[] p = item.mediaId.split(":");
        if (p.length < 2) return "q";
        switch (p[0]) {
            case "tr": return "l:" + p[1];
            case "at": return "at:" + p[1];
            case "ak": case "an": return "sa:" + p[1];
            case "sk": return "ss:" + p[1];
            default: return "q";
        }
    }

    @Nullable
    private static String artistOf(MediaItem item) {
        CharSequence a = item.mediaMetadata.artist;
        return a == null ? null : a.toString();
    }

    /**
     * The shuffle button on a queue in its own order (a list, an album): ExoPlayer's random order replaced by a mix drawn by
     * what was heard, the title playing first (System L-133). A radio grows as it plays and stays as it is. On the main thread.
     */
    private void bagShuffle() {
        if (mPlayer == null || mRadio || !mPlayer.getShuffleModeEnabled() || mPlayer.getMediaItemCount() < 3) return;
        int n = mPlayer.getMediaItemCount(), now = mPlayer.getCurrentMediaItemIndex();
        String queue = n + "|" + mPlayer.getMediaItemAt(0).mediaId + "|" + mPlayer.getMediaItemAt(n - 1).mediaId;
        if (queue.equals(mBagFor)) return;
        mBagFor = queue;
        List<Integer> at = new ArrayList<>();
        for (int i = 0; i < n; i++) if (i != now) at.add(i);
        int[] order = new int[n];
        int j = 0;
        order[j++] = now;
        String scope = scopeOf(mPlayer.getCurrentMediaItem());
        for (int i : MusicMix.INSTANCE.order(this, scope == null ? "q" : scope, at, i -> keyOf(mPlayer.getMediaItemAt(i)), i -> artistOf(mPlayer.getMediaItemAt(i)))) order[j++] = i;
        mPlayer.setShuffleOrder(new androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder(order, System.nanoTime()));
    }

    /** Die zuletzt geholte Statistik-Liste je Art: die Eintraege einer Seite und die Warteschlange zeigen dieselbe Folge. */
    private final java.util.Map<String, List<Plex.Item>> mStats = new java.util.concurrent.ConcurrentHashMap<>();

    List<Plex.Item> stat(Plex plex, String kind, boolean fresh) throws IOException {
        List<Plex.Item> l = fresh ? null : mStats.get(kind);
        if (l == null) { l = plex.statTracks(kind, QUEUE_MAX); mStats.put(kind, l); }
        return l;
    }

    int statTitle(String kind) {
        switch (kind) {
            case Plex.TOP: return R.string.music_stat_top;
            case Plex.RECENT: return R.string.music_stat_recent;
            case Plex.FORGOTTEN: return R.string.music_stat_forgotten;
            default: return R.string.music_stat_favorites;
        }
    }

    /** Titel und Stelle der Wiedergabe sichern. Treffer einer Suche ("sr:") gibt es nach einem Neustart nicht mehr. */
    private void remember() {
        MediaItem item = mPlayer.getCurrentMediaItem();
        /* Treffer einer Suche (auch per Sprache) und die Mischung eines Genres lassen sich nach einem Neustart nicht wieder aufbauen */
        if (item == null || item.mediaId.startsWith("sr:") || item.mediaId.startsWith("vr:") || item.mediaId.startsWith("gk:")
                || item.mediaId.startsWith("rk:")) return;
        Plex.prefs(this).edit().putString("last_id", item.mediaId)
                .putLong("last_pos", Math.max(0, mPlayer.getCurrentPosition())).apply();
    }

    @Nullable
    @Override
    public MediaLibrarySession onGetSession(@NonNull MediaSession.ControllerInfo controller) {
        return mSession;
    }

    @Override
    public void onDestroy() {
        sRunning = null;
        mMain.removeCallbacks(mKeep);
        mMain.removeCallbacks(mEndWatch);
        CarEq.INSTANCE.setSong(null);
        CarEq.INSTANCE.setOnSongShare(null);
        remember();
        mSession.release();
        mPlayer.release();
        mIo.shutdown();
        super.onDestroy();
    }

    /** Hinweis an die Oberflaeche im Auto: diesen Eintrag als Kachel zeigen (2 = Raster). */
    private static final String STYLE_SINGLE_ITEM = "android.media.browse.CONTENT_STYLE_SINGLE_ITEM_HINT";

    /**
     * System L-147 V3: the names of the lists and albums shown lately, by their id - what was heard is kept under its
     * name (MusicRecent) without asking the server again.
     */
    private static final Map<String, String> sTitles = java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<String, String>(64, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, String> eldest) { return size() > 2000; }
            });

    /** The name of a list or an album shown lately ("pl:…", "al:…"), or null. */
    @Nullable
    static String titleOf(String listId) { return sTitles.get(listId); }

    static MediaItem folder(String id, String title, String subtitle, android.net.Uri art) {
        if (id.startsWith("pl:") || id.startsWith("al:")) sTitles.put(id, title);
        android.os.Bundle extras = new android.os.Bundle();
        extras.putInt(STYLE_SINGLE_ITEM, 2);
        return new MediaItem.Builder().setMediaId(id).setMediaMetadata(new MediaMetadata.Builder()
                .setTitle(title).setSubtitle(subtitle).setIsBrowsable(true).setIsPlayable(false).setArtworkUri(art)
                .setExtras(extras).setMediaType(MediaMetadata.MEDIA_TYPE_PLAYLIST).build()).build();
    }

    /** Erster Eintrag jeder Liste: die ganze Liste in zufaelliger Reihenfolge. */
    static final int PAGE_MAX = 100;        /* Titel je Seite beim Blaettern */
    static final int QUEUE_MAX = 500;       /* Titel in der Warteschlange */
    static final int SHUFFLE_ALL = 2000;    /* bis hierher wird die ganze Liste gemischt */
    static final int CHUNK = 500, PIECE = 20;

    MediaItem shuffle(String key) {
        return shuffleOf("sh:" + key, R.string.music_shuffle_hint);
    }

    /** Ein Reiter der Sammlung: Wiedergabelisten, Kuenstler, Alben. */
    static final String LISTS = "pls", ARTISTS = "ars", ALBUMS = "als", GENRES = "ges", FOR_YOU = "fys", MOODS_ID = "mos";

    static MediaItem section(String id, String title) {
        return new MediaItem.Builder().setMediaId(id).setMediaMetadata(new MediaMetadata.Builder().setTitle(title)
                .setIsBrowsable(true).setIsPlayable(false).setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build()).build();
    }

    MediaItem shuffleOf(String id, int hint) {
        return shuffleOf(id, hint, null);
    }

    MediaItem shuffleOf(String id, int hint, @Nullable String title) {
        if (id.startsWith("rd:") || id.startsWith("ra:")) title = getString(R.string.music_radio);
        return new MediaItem.Builder().setMediaId(id).setMediaMetadata(new MediaMetadata.Builder()
                .setTitle(title != null ? title : getString(R.string.music_shuffle))
                .setArtist(getString(hint))
                .setIsBrowsable(false).setIsPlayable(true).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build()).build();
    }

    /** Titel fuer die Liste (ohne Adresse) bzw. fuer den Player (mit Adresse der Datei). */
    MediaItem track(String id, Plex.Item t, Plex plex, boolean playable) {
        MediaMetadata.Builder m = new MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist)
                .setAlbumTitle(t.album).setIsBrowsable(false).setIsPlayable(true)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC);
        /* abonnierte Listen (Offline): Bild und Datei vom Geraet, sonst vom Server */
        java.io.File artFile = Offline.art(this, t.thumb);
        if (artFile != null) m.setArtworkUri(Offline.fileUri(artFile));
        else if (plex != null && t.thumb != null) m.setArtworkUri(plex.art(t.thumb, ART_PX));
        /* Bewertung (fuenf Sterne, halbe moeglich) und der Schluessel des Titels am Server, um sie zu aendern */
        m.setUserRating(t.stars > 0 ? new androidx.media3.common.StarRating(5, t.stars / 2f) : new androidx.media3.common.StarRating(5));
        Bundle extras = new Bundle();
        extras.putString(EXTRA_KEY, t.key);
        extras.putLong(EXTRA_DUR, t.durationMs);
        m.setExtras(extras);
        MediaItem.Builder b = new MediaItem.Builder().setMediaId(id).setMediaMetadata(m.build());
        java.io.File file = playable ? Offline.track(this, t.key) : null;
        if (file != null) b.setUri(Offline.fileUri(file));
        else if (playable && plex != null && t.part != null) b.setUri(plex.media(t.part));
        return b.build();
    }

    /** Der Ausschnitt, den der Aufrufer verlangt: media3 bricht ab, wenn eine Antwort laenger als die Seite ist. */
    static ImmutableList<MediaItem> page(ImmutableList<MediaItem> all, int page, int pageSize) {
        if (pageSize <= 0 || pageSize == Integer.MAX_VALUE) return all;
        long from = (long) Math.max(0, page) * pageSize;
        if (from >= all.size()) return ImmutableList.of();
        return all.subList((int) from, (int) Math.min(all.size(), from + pageSize));
    }

    /** Noch kein Server verbunden (Anmeldung am Telefon steht aus). */
    private static final class NotSetUp extends IOException {
        NotSetUp() { super("nicht eingerichtet"); }
    }

    /** Was die Oberflaeche im Auto bei einem Fehler zeigt: in Worten, die sagen, was zu tun ist. Nie Adressen. */
    <T> LibraryResult<T> failed(String what, IOException e) {
        Log.w(TAG, what + ": " + e.getClass().getSimpleName());
        return LibraryResult.ofError(new androidx.media3.session.SessionError(androidx.media3.session.SessionError.ERROR_IO,
                getString(errorText(e))));
    }

    /**
     * Warum es nicht ging, so genau wie das Geraet es weiss (Testfahrt B12: "Server-Error" am WLAN des Autos,
     * dessen Bestaetigungsseite noch offen war): kein Netz, Netz ohne Internet, Anmeldung abgelaufen, sonst der Server.
     */
    private int errorText(IOException e) {
        if (e instanceof NotSetUp) return R.string.music_error_setup;
        try {
            android.net.ConnectivityManager cm = getSystemService(android.net.ConnectivityManager.class);
            android.net.Network n = cm.getActiveNetwork();
            android.net.NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
            if (nc == null) return R.string.music_error_offline;
            if (nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)) return R.string.music_error_portal;
            if (!nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                return nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                        ? R.string.music_error_wifi_no_internet : R.string.music_error_offline;
            }
        } catch (RuntimeException ignored) {
        }
        String m = e.getMessage();
        if (m != null && m.contains("401")) return R.string.music_error_login;
        return R.string.music_error_server;
    }

    Plex plex() throws IOException {
        Plex p = PlexAccount.current(this);
        if (p == null) throw new NotSetUp();
        return p;
    }
}
