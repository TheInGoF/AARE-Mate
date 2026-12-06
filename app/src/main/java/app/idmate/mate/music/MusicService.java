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
    private MusicCallback mCallback;
    /** Wortschatz fuer Sprachwuensche: Kuenstler und Alben der Sammlung, einige Stunden gemerkt. */
    private List<VoiceMatch.Name> mVocab;
    private long mVocabAt;

    /**
     * Sprachwunsch (O56): erkannter Text -> Kuenstler oder Album der eigenen Sammlung (Abgleich nach Schreibweise und Klang,
     * VoiceMatch) -> spielt es: ein Album von vorn, einen Kuenstler gemischt. [done] bekommt, was gespielt wird, oder null.
     * Falsch, wenn Mate Musik gerade nicht laeuft.
     */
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

    public static boolean voice(String text, java.util.function.Consumer<String> done) {
        MusicService s = sRunning;
        if (s == null) return false;
        s.mIo.execute(() -> {
            String said = null;
            try {
                Plex plex = s.plex();
                long now = System.currentTimeMillis();
                if (s.mVocab == null || now - s.mVocabAt > 6 * 3600_000L) {
                    List<VoiceMatch.Name> v = new ArrayList<>();
                    for (Plex.Item a : plex.artists(0, 20000))
                        v.add(new VoiceMatch.Name(VoiceMatch.Kind.ARTIST, a.key, a.title, ""));
                    for (Plex.Item a : plex.albums(0, 50000))
                        v.add(new VoiceMatch.Name(VoiceMatch.Kind.ALBUM, a.key, a.title,
                                a.album != null && !a.album.isEmpty() ? a.album : (a.artist == null ? "" : a.artist)));  /* beim Album: parentTitle = Kuenstler */
                    for (Plex.Item a : plex.playlists())
                        v.add(new VoiceMatch.Name(VoiceMatch.Kind.PLAYLIST, a.key, a.title, ""));
                    s.mVocab = v;
                    s.mVocabAt = now;
                    Log.i(TAG, "Wortschatz fuer Sprachwuensche: " + v.size() + " Namen");
                }
                /* L-105: Lieblingslieder, Meistgespieltes, "was Aehnliches", eine Stimmung */
                Object[] special = s.voiceSpecial(text, plex);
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
                VoiceMatch.Hit hit = VoiceMatch.INSTANCE.pick(text, s.mVocab);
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
            public void onMediaItemTransition(@Nullable MediaItem item, int reason) { remember(); level(); song(); radioMore(); }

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

    /**
     * Eine Stimme spricht (Nachricht wird vorgelesen): die Musik geht auf den eingestellten Anteil (Vorgabe ein Zehntel).
     * Der Player nimmt sich beim Verlust des Ton-Vorrangs selbst auf ein Fuenftel zurueck.
     */
    private static volatile MusicService sRunning;

    public static void voice(boolean speaking, int percent) {
        MusicService s = sRunning;
        /* der Player selbst geht auf 20 %; der Rest bis zum gewuenschten Wert kommt von hier (hoechstens 20 %) */
        float rest = Math.max(0f, Math.min(1f, percent / 20f));
        if (s != null) s.mMain.post(() -> { s.mVoice = speaking ? rest : 1f; s.volume(); });
    }

    /*
     * Lautstaerke-Anpassung: Plex misst die Lautheit jedes Titels und nennt, um wie viele dB er vom Bezugspegel abweicht.
     * Laute Titel werden um diesen Wert zurueckgenommen, leise bis zur Reserve angehoben (ueber 100 % kann der Player nicht).
     */
    private static final float LEVEL_MIN_DB = -20f;
    private float mBoostDb;     /* Anhebung ueber den Bezugspegel des Servers, aus den Einstellungen */
    private float mVoice = 1f, mLevel = 1f;
    private final java.util.Map<String, Float> mGains = java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<String, Float>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, Float> e) { return size() > 300; }
    });

    private void volume() {
        if (mPlayer != null) mPlayer.setVolume(mLevel * mVoice);
    }

    @Nullable
    static String keyOf(@Nullable MediaItem item) {
        Bundle x = item == null ? null : item.mediaMetadata.extras;
        return x == null ? null : x.getString(EXTRA_KEY);
    }

    /** Den Pegel des laufenden Titels einstellen und den des naechsten schon holen (auf dem Hauptfaden rufen). */
    private void level() {
        if (mPlayer == null) return;
        net.prototux.aare.Settings settings = new net.prototux.aare.Settings(this);
        boolean on = settings.getMusicLevel();
        mBoostDb = settings.getMusicLevelBoostDb();
        String key = on ? keyOf(mPlayer.getCurrentMediaItem()) : null;
        Float known = key == null ? null : mGains.get(key);
        /* unbekannt: bis der Wert da ist, den bisherigen Pegel halten - kein Sprung nach oben mitten im Einsatz */
        if (!on) mLevel = 1f;
        else if (known != null) mLevel = factor(known);
        volume();
        int next = mPlayer.getNextMediaItemIndex();
        String after = on && next != C.INDEX_UNSET ? keyOf(mPlayer.getMediaItemAt(next)) : null;
        for (String k : new String[] { known == null ? key : null, after }) {
            if (k == null || mGains.containsKey(k)) continue;
            mIo.execute(() -> {
                float gain = Float.NaN;
                try {
                    Plex plex = Plex.load(this);
                    if (plex != null) {
                        float[] l = plex.loudness(k);
                        gain = l[0];
                        Log.i(TAG, "Pegel " + k + ": gain " + l[0] + " dB, Album " + l[1] + " dB, Lautheit " + l[2] + ", Spitze " + l[3]);
                    }
                } catch (Exception e) {
                    return;     /* spaeter noch einmal */
                }
                mGains.put(k, gain);
                mMain.post(() -> { if (mPlayer != null && k.equals(keyOf(mPlayer.getCurrentMediaItem()))) level(); });
            });
        }
    }

    private float factor(float gainDb) {
        if (Float.isNaN(gainDb)) return 1f;
        float db = Math.max(LEVEL_MIN_DB, Math.min(0f, gainDb + mBoostDb));
        return (float) Math.pow(10, db / 20);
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
    private Object[] voiceSpecial(String text, Plex plex) throws IOException {
        String t = text.toLowerCase(java.util.Locale.GERMAN);
        String kind = t.contains("liebling") || t.contains("favorit") ? Plex.FAVORITES
                : t.contains("meistgespielt") || t.contains("meist gespielt") || t.contains("am meisten") || t.contains("am häufigsten") ? Plex.TOP
                : t.contains("lange nicht") ? Plex.FORGOTTEN
                : t.contains("zuletzt") ? Plex.RECENT : null;
        if (kind != null) {
            List<Plex.Item> l = new ArrayList<>(stat(plex, kind, true));
            if (l.isEmpty()) return null;
            List<MediaItem> out = new ArrayList<>();
            for (int i = 0; i < l.size(); i++) out.add(track("rk:" + l.get(i).key, l.get(i), plex, true));
            return new Object[] { mixed("ss:" + kind, out), getString(statTitle(kind)), false };
        }
        if (t.contains("ähnlich") || t.contains("aehnlich") || t.contains("mehr davon") || t.contains("so was") || t.contains("sowas") || t.contains("radio")) {
            String[] k = new String[1];
            java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
            mMain.post(() -> { k[0] = keyOf(mPlayer.getCurrentMediaItem()); done.countDown(); });
            try { done.await(2, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
            if (k[0] == null) return null;
            Plex.Item seed = plex.track(k[0]);
            if (seed == null) return null;
            List<Plex.Item> seeds = new ArrayList<>();
            seeds.add(seed);
            List<MediaItem> q = radio(plex, seeds);
            if (!q.isEmpty()) q.remove(0);   /* der laufende Titel ist schon zu hoeren */
            return q.isEmpty() ? null : new Object[] { q, getString(R.string.music_voice_similar, seed.title), true };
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
        for (Plex.Item x : l) out.add(track("rk:" + x.key, x, plex, true));
        return new Object[] { mixed("sm:voice", out), getString(R.string.music_voice_mood), false };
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

    /** Netz mit Internet (geprueft vom System)? Ohne spielen abonnierte Listen nur ihre geladenen Titel. */
    private boolean online() {
        try {
            android.net.ConnectivityManager cm = getSystemService(android.net.ConnectivityManager.class);
            android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
            return nc != null && nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Die Titel einer abonnierten Liste, ohne Netz nur die geladenen: { Index in der Liste, Titel }. Null = nicht offline. */
    List<Object[]> offlineTracks(String key) {
        List<Plex.Item> l = Offline.list(this, key);
        if (l == null) return null;
        boolean net = online();
        List<Object[]> out = new ArrayList<>();
        for (int i = 0; i < l.size(); i++)
            if (net || Offline.track(this, l.get(i).key) != null) out.add(new Object[] { i, l.get(i) });
        return out;
    }

    LibraryResult<ImmutableList<MediaItem>> offlineChildren(String parentId, int page, int size, @Nullable LibraryParams params) {
        if (!parentId.startsWith("pl:")) return null;
        String key = parentId.substring(3);
        List<Object[]> l = offlineTracks(key);
        if (l == null) return null;
        Plex plex = Plex.load(this);
        /* wie online: Eintrag 0 ist "Mischen", Eintrag g >= 1 der Titel g - 1 */
        ImmutableList.Builder<MediaItem> out = ImmutableList.builder();
        long from = (long) Math.max(0, page) * size;
        if (from == 0 && l.size() > 1) out.add(shuffle(key));
        int first = (int) Math.max(0, from - 1), want = from == 0 ? size - 1 : size;
        for (int i = first; i < Math.min(l.size(), first + want); i++)
            out.add(track("tr:" + key + ":" + l.get(i)[0], (Plex.Item) l.get(i)[1], plex, false));
        return LibraryResult.ofItemList(out.build(), params);
    }

    /** Warteschlange aus einer abonnierten Liste ("tr:", "pl:", "sh:"); null, wenn die Liste nicht offline vorliegt. */
    MediaSession.MediaItemsWithStartPosition offlineQueue(String id, long positionMs) {
        if (!(id.startsWith("tr:") || id.startsWith("pl:") || id.startsWith("sh:"))) return null;
        String[] p = id.split(":");
        if (p.length < 2) return null;
        List<Object[]> l = offlineTracks(p[1]);
        if (l == null || l.isEmpty()) return null;
        Plex plex = Plex.load(this);
        List<MediaItem> out = new ArrayList<>();
        int start = 0;
        if (id.startsWith("sh:")) {
            /* System L-133: without a net the songs on the tablet, mixed by the same history as online */
            List<MediaItem> picked = new ArrayList<>();
            for (Object[] o : l) picked.add(track("tr:" + p[1] + ":" + o[0], (Plex.Item) o[1], plex, true));
            picked = mixed(scopeOfMix(id.startsWith("sh:") ? "sh:" + p[1] : id), picked);
            out.addAll(picked.subList(0, Math.min(picked.size(), QUEUE_MAX)));
        } else {
            int at = id.startsWith("tr:") && p.length > 2 ? Integer.parseInt(p[2]) : 0;
            /* ganz hinein, wenn sie passt; sonst ab dem angetippten Titel */
            int from = 0;
            for (int i = 0; i < l.size(); i++) if ((int) l.get(i)[0] <= at) start = i;
            if (l.size() > QUEUE_MAX) { from = start; start = 0; }
            for (int i = from; i < Math.min(l.size(), from + QUEUE_MAX); i++)
                out.add(track("tr:" + p[1] + ":" + l.get(i)[0], (Plex.Item) l.get(i)[1], plex, true));
        }
        return new MediaSession.MediaItemsWithStartPosition(out, start, positionMs);
    }
}
