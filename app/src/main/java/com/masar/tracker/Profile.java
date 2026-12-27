package com.masar.tracker;

/**
 * Motion model per activity. q is the white-acceleration spectral density of the
 * constant-velocity Kalman model (m^2/s^3): low q = smooth, trusts momentum;
 * high q = follows sharp turns and speed changes. qAlt is the same for altitude.
 */
enum Profile {
    // Dune bashing: open sky, hard acceleration, sliding crest turns, 20-60 m climbs in seconds.
    DUNES("Off-road / Dunes", 6.0, 3.0, 0.8, 0.4, 10.0, 1.5),
    WALK("Walk / Hike", 0.5, 2.0, 0.5, 0.3, 2.0, 0.01),
    RUN("Run", 1.5, 2.5, 1.0, 0.4, 4.0, 0.02),
    BIKE("Bike", 3.0, 4.0, 1.5, 0.5, 8.0, 0.05),
    DRIVE("Road drive", 8.0, 8.0, 2.0, 0.6, 20.0, 0.2);

    final String label;
    final double q, minStep, movingSpeed, stillSpeed, initVelStd, qAlt;

    Profile(String label, double q, double minStep, double movingSpeed, double stillSpeed, double initVelStd, double qAlt) {
        this.label = label;
        this.q = q;
        this.minStep = minStep;
        this.movingSpeed = movingSpeed;
        this.stillSpeed = stillSpeed;
        this.initVelStd = initVelStd;
        this.qAlt = qAlt;
    }

    static Profile parse(String s) {
        try {
            return valueOf(s);
        } catch (Exception e) {
            return DUNES;
        }
    }
}
