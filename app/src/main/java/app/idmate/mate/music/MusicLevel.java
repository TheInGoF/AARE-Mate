// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.music;

import static app.idmate.mate.music.MusicService.TAG;
import static app.idmate.mate.music.MusicService.keyOf;

import android.util.Log;
import androidx.media3.common.C;

/** Pegel der Musik: je Titel nach der Lautheit von Plex, dazu leiser, solange eine Stimme spricht. Auf dem Hauptfaden. */
final class MusicLevel {
    private final MusicService s;

    MusicLevel(MusicService service) { s = service; }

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
        if (s.mPlayer != null) s.mPlayer.setVolume(mLevel * mVoice);
    }

    /** Den Pegel des laufenden Titels einstellen und den des naechsten schon holen (auf dem Hauptfaden rufen). */
    void level() {
        if (s.mPlayer == null) return;
        net.prototux.aare.Settings settings = new net.prototux.aare.Settings(s);
        boolean on = settings.getMusicLevel();
        mBoostDb = settings.getMusicLevelBoostDb();
        String key = on ? keyOf(s.mPlayer.getCurrentMediaItem()) : null;
        Float known = key == null ? null : mGains.get(key);
        /* unbekannt: bis der Wert da ist, den bisherigen Pegel halten - kein Sprung nach oben mitten im Einsatz */
        if (!on) mLevel = 1f;
        else if (known != null) mLevel = factor(known);
        volume();
        int next = s.mPlayer.getNextMediaItemIndex();
        String after = on && next != C.INDEX_UNSET ? keyOf(s.mPlayer.getMediaItemAt(next)) : null;
        for (String k : new String[] { known == null ? key : null, after }) {
            if (k == null || mGains.containsKey(k)) continue;
            s.mIo.execute(() -> {
                float gain = Float.NaN;
                try {
                    Plex plex = Plex.load(s);
                    if (plex != null) {
                        float[] l = plex.loudness(k);
                        gain = l[0];
                        Log.i(TAG, "Pegel " + k + ": gain " + l[0] + " dB, Album " + l[1] + " dB, Lautheit " + l[2] + ", Spitze " + l[3]);
                    }
                } catch (Exception e) {
                    return;     /* spaeter noch einmal */
                }
                mGains.put(k, gain);
                s.mMain.post(() -> { if (s.mPlayer != null && k.equals(keyOf(s.mPlayer.getCurrentMediaItem()))) level(); });
            });
        }
    }

    private float factor(float gainDb) {
        if (Float.isNaN(gainDb)) return 1f;
        float db = Math.max(LEVEL_MIN_DB, Math.min(0f, gainDb + mBoostDb));
        return (float) Math.pow(10, db / 20);
    }

    /** Eine Stimme spricht ([share] &lt; 1) oder ist fertig (1): der Anteil der Musik daneben. */
    void voice(float share) {
        mVoice = share;
        volume();
    }
}
