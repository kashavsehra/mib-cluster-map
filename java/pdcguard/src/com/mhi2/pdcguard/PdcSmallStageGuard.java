package com.mhi2.pdcguard;
import java.lang.reflect.Method;

public final class PdcSmallStageGuard {
    private static volatile int stageState;
    private static Object liveWidget;
    private static int savedStage = -1;

    public static synchronized void setProtected(Object widget, boolean active) {
        if (widget == null) return;
        try {
            Method setter = widget.getClass().getMethod("setSmallStageType", new Class[]{int.class});
            if (active && stageState == 0) {
                Method getter = widget.getClass().getMethod("getSmallStageType", new Class[0]);
                savedStage = ((Integer) getter.invoke(widget, new Object[0])).intValue();
                liveWidget = widget;
                setter.invoke(widget, new Object[]{new Integer(6)});
                stageState = 1;
            } else if (!active && stageState == 1 && liveWidget == widget) {
                setter.invoke(widget, new Object[]{new Integer(savedStage >= 0 ? savedStage : 1)});
                stageState = 0;
                liveWidget = null;
            }
        } catch (Throwable ignored) {}
    }

    public static boolean isGuarded() { return stageState == 1; }
}
