package dev.sscu;

public interface KnockoutHolder {
    void sscu$startKnockout(Knockout knockout);

    void sscu$startHitstop(int ticks, boolean keepRed);

    boolean sscu$isProtected();
}
