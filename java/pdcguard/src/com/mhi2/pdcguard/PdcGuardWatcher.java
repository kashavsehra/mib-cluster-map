package com.mhi2.pdcguard;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Timer;
import java.util.TimerTask;
import java.util.Vector;

public final class PdcGuardWatcher {
    private static Object bundleContext;
    private static Object hmiService;
    private static Object parkingController;
    private static boolean projectionActive;
    private static boolean listenerHooked;
    private static Timer timer;

    public static synchronized void setBundleContext(Object bc) {
        bundleContext = bc;
    }

    public static synchronized void setProjectionActive(boolean active) {
        projectionActive = active;
        if (!active) {
            releaseActiveScreen();
        }
    }

    public static synchronized void start() {
        if (timer != null) return;
        timer = new Timer(true);
        timer.scheduleAtFixedRate(new TimerTask() {
            public void run() {
                poll();
            }
        }, 50L, 50L);
    }

    private static void poll() {
        try {
            discoverServices();
            Object screen = findActiveProjectionScreen();
            if (screen == null) {
                if (PdcSmallStageGuard.isGuarded()) {
                    releaseActiveScreen();
                }
                return;
            }
            if (isStandaloneOpsActive()) {
                PdcSmallStageGuard.setProtected(screen, true);
            } else if (PdcSmallStageGuard.isGuarded()) {
                PdcSmallStageGuard.setProtected(screen, false);
            }
        } catch (Throwable ignored) {}
    }

    private static void discoverServices() {
        Object bc;
        synchronized (PdcGuardWatcher.class) {
            if (hmiService != null && parkingController != null && listenerHooked) return;
            bc = bundleContext;
        }
        if (bc == null) return;
        try {
            Method getRefs = bc.getClass().getMethod("getServiceReferences", new Class[]{String.class, String.class});
            Object[] refs = (Object[]) getRefs.invoke(bc, new Object[]{null, null});
            if (refs == null) return;
            Class refCls = Class.forName("org.osgi.framework.ServiceReference");
            Method getSvc = bc.getClass().getMethod("getService", new Class[]{refCls});
            Vector queue = new Vector();
            Vector visited = new Vector();
            for (int i = 0; i < refs.length; i++) {
                if (refs[i] != null) queue.addElement(getSvc.invoke(bc, new Object[]{refs[i]}));
            }
            int depth = 0;
            while (!queue.isEmpty() && depth < 4) {
                Vector next = new Vector();
                for (int i = 0; i < queue.size(); i++) {
                    Object obj = queue.elementAt(i);
                    if (obj == null || seen(visited, obj)) continue;
                    visited.addElement(obj);
                    inspectObject(obj);
                    walkFields(obj, next);
                }
                queue = next;
                depth++;
            }
        } catch (Throwable ignored) {}
    }

    private static void inspectObject(Object obj) {
        String name = obj.getClass().getName();
        if (name.indexOf("HMIService") >= 0 && hmiService == null) {
            hmiService = obj;
        } else if (name.indexOf("ParkingSystemControllerComponentEvo") >= 0 && parkingController == null) {
            parkingController = obj;
        } else if (name.indexOf("ExternalEventsListener") >= 0 && !listenerHooked) {
            wrapCombiStageListener(obj);
        }
    }

    private static void wrapCombiStageListener(final Object target) {
        try {
            Class listenerIfc = Class.forName("de.audi.atip.hmi.MMICombiStageListener");
            Object proxy = Proxy.newProxyInstance(
                listenerIfc.getClassLoader(),
                new Class[]{listenerIfc},
                new InvocationHandler() {
                    public Object invoke(Object p, Method m, Object[] args) throws Throwable {
                        if ("viewSizeChanged".equals(m.getName()) && args != null && args.length == 1
                            && args[0] instanceof Integer && ((Integer) args[0]).intValue() == 1
                            && PdcSmallStageGuard.isGuarded()) {
                            return null;
                        }
                        return m.invoke(target, args);
                    }
                }
            );
            Method reg = hmiService.getClass().getMethod("addMMICombiStageListener", new Class[]{listenerIfc});
            reg.invoke(hmiService, new Object[]{proxy});
            listenerHooked = true;
        } catch (Throwable ignored) {}
    }

    private static Object findActiveProjectionScreen() {
        if (hmiService == null) return null;
        try {
            Method getRoot = hmiService.getClass().getMethod("getRootWindow", new Class[]{int.class});
            Object root = getRoot.invoke(hmiService, new Object[]{new Integer(0)});
            if (root == null) return null;
            Method getCur = root.getClass().getMethod("getCurrentScreen", new Class[0]);
            Object screen = getCur.invoke(root, new Object[0]);
            if (screen == null) return null;
            Method getId = screen.getClass().getMethod("getID", new Class[0]);
            int id = ((Integer) getId.invoke(screen, new Object[0])).intValue();
            return (id == 3200000 || projectionActive) ? screen : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean isStandaloneOpsActive() {
        if (parkingController == null) return false;
        try {
            Field contentField = findField(parkingController.getClass(), "currentDisplayContent");
            if (contentField == null) return false;
            Object dc = contentField.get(parkingController);
            if (dc == null) return false;
            int popup = ((Integer) dc.getClass().getMethod("getPopup", new Class[0]).invoke(dc, new Object[0])).intValue();
            int mode = ((Integer) dc.getClass().getMethod("getMode", new Class[0]).invoke(dc, new Object[0])).intValue();
            if (mode == 12) return false;
            return popup == 1 || popup == 4 || popup == 7 || popup == 17;
        } catch (Throwable t) {
            return false;
        }
    }

    private static void releaseActiveScreen() {
        Object screen = findActiveProjectionScreen();
        if (screen != null) PdcSmallStageGuard.setProtected(screen, false);
    }

    private static void walkFields(Object obj, Vector out) {
        Class c = obj.getClass();
        if (c.getName().startsWith("java.") || c.getName().startsWith("org.osgi.")) return;
        while (c != null) {
            Field[] fs = c.getDeclaredFields();
            for (int i = 0; i < fs.length; i++) {
                try {
                    fs[i].setAccessible(true);
                    Object v = fs[i].get(obj);
                    if (v != null && !seen(out, v)) out.addElement(v);
                } catch (Throwable ignored) {}
            }
            c = c.getSuperclass();
        }
    }

    private static Field findField(Class c, String name) {
        while (c != null) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (Throwable ignored) {}
            c = c.getSuperclass();
        }
        return null;
    }

    private static boolean seen(Vector v, Object o) {
        for (int i = 0; i < v.size(); i++) {
            if (v.elementAt(i) == o) return true;
        }
        return false;
    }
}
