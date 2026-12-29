package com.mg4.zorst.audio;

import com.mg4.zorst.telemetry.DriveSignal;

/**
 * How hard the engine should be heard working. The pedal leads because it is the earliest signal.
 * Drivetrain power only corrects it: it drives the sound under cruise control, and it takes load away
 * while an electric car is still regenerating with the pedal slightly pressed.
 */
final class DriveLoad {
    private double released, cruise, trust = 1, value;

    private static double ease(double from, double to, double dt, double tau) {
        return from + (to - from) * (1 - Math.exp(-dt / tau));
    }

    double update(double dt, DriveSignal s) {
        double pedal = s.ready ? s.throttle01 : 0, power = s.ready ? s.powerSigned : 0;
        boolean pressed = pedal > .02;
        released = pressed ? 0 : released + dt;
        // Power lags a pedal lift, so it may only take over once the lift itself has faded.
        boolean cruising = released > .6 && power > .03;
        cruise = ease(cruise, cruising ? power : 0, dt, cruising ? .15 : .08);
        boolean regenerating = pressed && pedal < .35 && power < -.02;
        trust = ease(trust, regenerating ? .3 : 1, dt, regenerating ? .30 : .03);
        return value = Math.max(pedal * trust, cruise);
    }

    double value() { return value; }
}
