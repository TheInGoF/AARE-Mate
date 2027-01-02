// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
/*
 * IDmate Auto: die eine Stelle, an der die Fahrzeugdaten zusammenlaufen. Mates Autobildschirm (DashView) und
 * die Seite am Tablet (SetupActivity) benutzen dieselbe Telemetry und dieselben Quellen.
 *
 * Schalter der Fehlersuche "Quelle": beide (Vorrang nach Zeitstempel), nur Server, nur Stick. Die Quelle Stick
 * (Bluetooth, StickLink) braucht die Firmware mit "Live-Daten ueber Bluetooth" und eine Kopplung.
 */
package app.idmate.mate.link;

import android.content.Context;
import android.content.SharedPreferences;
import app.idmate.mate.dash.DashView;
import app.idmate.mate.link.obd.ObdLink;
import app.idmate.mate.link.obd.ObdModule;
import java.util.concurrent.CopyOnWriteArrayList;

public final class VehicleHub {
    static final String MODE_ALL = "all", MODE_BACKEND = "backend", MODE_STICK = "stick", MODE_CAR = "car";

    private static VehicleHub sHub;

    public static synchronized VehicleHub get(Context c) {
        if (sHub == null) sHub = new VehicleHub(c.getApplicationContext());
        return sHub;
    }

    public final Telemetry telemetry = new Telemetry();
    private final Context mCtx;
    private final CopyOnWriteArrayList<Runnable> mListeners = new CopyOnWriteArrayList<>();
    private int mUsers;
    private boolean mSending;      /* the telemetry sender (link/send) wants the stick, also without a session */
    private ReadApi mApi;
    private StickLink mStick;
    private ObdLink mObd;
    private boolean mCarConnected;

    private VehicleHub(Context c) {
        mCtx = c;
        applyMode();
    }

    private SharedPreferences prefs() {
        return mCtx.getSharedPreferences("dash_hub", Context.MODE_PRIVATE);
    }

    String mode() {
        return prefs().getString("mode", MODE_ALL);
    }

    /** Quelle umschalten; verwirft die angezeigten Werte, damit nichts aus der anderen Quelle stehen bleibt. */
    synchronized void mode(String mode) {
        prefs().edit().putString("mode", mode).apply();
        applyMode();
        restart();
    }

    private void applyMode() {
        String m = mode();
        telemetry.only(MODE_BACKEND.equals(m) ? ReadApi.SRC : MODE_STICK.equals(m) ? "stick"
                : MODE_CAR.equals(m) ? "car" : null);
    }

    /**
     * Diagnose der Quellen (backend, stick, car: Alter, Anzahl, Luecken) auf dem Dashboard zeigen. Aus als Vorgabe:
     * sie lag ueber den Werten des Dashboards (Wunsch des Benutzers 15.11.2026: nur unten rechts, abschaltbar).
     */
    public boolean showDiagnosis() {
        return prefs().getBoolean("diagnosis", false);
    }

    public void showDiagnosis(boolean on) {
        prefs().edit().putBoolean("diagnosis", on).apply();
    }

    /** Stick benutzen (am Tablet eingeschaltet, sobald der Benutzer "Stick suchen" gewaehlt hat). */
    public boolean stickEnabled() {
        return prefs().getBoolean("stick", false);
    }

    synchronized void stickEnabled(boolean on) {
        if (on) StickLink.pairNow();
        prefs().edit().putBoolean("stick", on).apply();
        if (!on) StickLink.forget(mCtx);
        restart();
    }

    public boolean linked() {
        return Link.load(mCtx) != null;
    }

    public void listen(Runnable r) {
        mListeners.add(r);
    }

    public void unlisten(Runnable r) {
        mListeners.remove(r);
    }

    private void changed() {
        for (Runnable r : mListeners) r.run();
    }

    /** Ein Nutzer mehr (Android-Auto-Sitzung oder offene Seite): Quellen laufen, solange es Nutzer gibt. */
    public synchronized void acquire() {
        if (mUsers++ == 0) { startApi(); startStick(); }
    }

    public synchronized void release() {
        if (--mUsers <= 0) {
            mUsers = 0;
            stopApi();
            if (!mSending) stopStick();
        }
    }

    /**
     * System L-157: the stick stays connected while Mate sends to IDmate, the server's read API is asked only for users.
     */
    public synchronized void sending(boolean on) {
        mSending = on;
        if (on) startStick();
        else if (mUsers == 0) stopStick();
    }

    public synchronized boolean sending() {
        return mSending;
    }

    /**
     * Android Auto connected or gone. Only in between Mate asks the car itself through an ELM module (System L-163, E-070):
     * the end shuts the line at once.
     */
    public synchronized void carConnected(boolean on) {
        mCarConnected = on;
        stopObd();
        if (on) startObd();
    }

    /** The asking while it runs, else null. */
    public synchronized ObdLink obd() {
        return mObd;
    }

    /** Another module chosen, or none. */
    public synchronized void obdChanged() {
        stopObd();
        startObd();
        changed();
    }

    private void startObd() {
        if (!mCarConnected || mObd != null || !MODE_ALL.equals(mode())) return;
        ObdModule m = ObdModule.load(mCtx);
        if (m == null) return;
        mObd = m.link(mCtx, telemetry, this::changed);
        Thread t = new Thread(mObd, "mate-obd");
        t.setDaemon(true);
        t.start();
    }

    private void stopObd() {
        if (mObd != null) mObd.stop();
        mObd = null;
    }

    /** Nach geaenderter Verbindung oder Quelle neu starten. */
    synchronized void restart() {
        stopApi();
        stopStick();
        stopObd();
        startObd();
        if (mUsers > 0) startApi();
        if (mUsers > 0 || mSending) startStick();
        changed();
    }

    /** Asks the reader for the rain raster ({@link ReadApi#wantRain}); false without a reader or once it has answered lately. */
    synchronized boolean awaitsRain() {
        if (mApi == null) return false;
        mApi.wantRain();
        return !mApi.rainFresh();
    }

    private void startApi() {
        Link link = Link.load(mCtx);
        if (link != null && !MODE_STICK.equals(mode()) && !MODE_CAR.equals(mode())) {
            mApi = new ReadApi(mCtx, link, telemetry, this::changed);
            mApi.start();
        }
    }

    private void startStick() {
        if (mStick != null) return;
        if (!MODE_BACKEND.equals(mode()) && !MODE_CAR.equals(mode()) && stickEnabled()) {
            mStick = new StickLink(mCtx, telemetry, this::changed);
            mStick.start();
        }
    }

    private void stopApi() {
        if (mApi != null) mApi.stop();
        mApi = null;
    }

    private void stopStick() {
        if (mStick != null) mStick.stop();
        mStick = null;
    }
}
