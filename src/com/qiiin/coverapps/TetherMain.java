package com.qiiin.coverapps;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.Executor;

/**
 * Hotspot langsung tanpa mbukak Pengaturan.
 *
 * Mlaku minangka root liwat app_process saka LauncherService:
 *   CLASSPATH=<base.apk> app_process /system/bin \
 *       com.qiiin.coverapps.TetherMain start|stop
 *
 * TetheringManager.startTethering nganggo SoftApConfiguration sing wis
 * kesimpen (SSID/password/band saka setelan HP) lan ngaktifake internet
 * tethering tenan, beda karo `cmd wifi start-softap` sing mung local-only
 * tanpa sharing internet. API iki system API, mula diakses nganggo
 * reflection saka proses root; saka uid app biasa bakal ditolak
 * TETHER_PRIVILEGED.
 */
public class TetherMain {
    private static final int TETHERING_WIFI = 0;

    public static void main(String[] args) {
        String action = args.length > 0 ? args[0] : "";
        // app_process ora nyiapke main looper; ActivityThread.systemMain
        // butuh Handler ing thread iki.
        Looper.prepareMainLooper();
        try {
            Class<?> atClass = Class.forName("android.app.ActivityThread");
            Object thread = atClass.getMethod("systemMain").invoke(null);
            Context ctx = (Context) atClass
                    .getMethod("getSystemContext").invoke(thread);
            Object tm = ctx.getSystemService("tethering");
            if (tm == null) {
                System.out.println("tethering service null");
                System.exit(2);
            }
            if ("stop".equals(action)) {
                tm.getClass().getMethod("stopTethering", int.class)
                        .invoke(tm, TETHERING_WIFI);
                System.out.println("hotspot stop requested");
                // Wenehi wektu tethering service ngrampungke stop.
                Thread.sleep(1500);
                System.exit(0);
            }
            if (!"start".equals(action)) {
                System.out.println("usage: TetherMain start|stop");
                System.exit(2);
            }

            Class<?> reqClass = Class.forName(
                    "android.net.TetheringManager$TetheringRequest");
            Class<?> builderClass = Class.forName(
                    "android.net.TetheringManager$TetheringRequest$Builder");
            Object builder = builderClass
                    .getConstructor(int.class).newInstance(TETHERING_WIFI);
            try {
                builderClass.getMethod(
                        "setShouldShowEntitlementUi", boolean.class)
                        .invoke(builder, false);
            } catch (Exception ignored) { }
            try {
                builderClass.getMethod(
                        "setExemptFromEntitlementCheck", boolean.class)
                        .invoke(builder, true);
            } catch (Exception ignored) { }
            Object request = builderClass.getMethod("build").invoke(builder);

            Class<?> cbClass = Class.forName(
                    "android.net.TetheringManager$StartTetheringCallback");
            InvocationHandler handler = new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method method,
                                     Object[] mArgs) {
                    String name = method.getName();
                    if ("onTetheringStarted".equals(name)) {
                        System.out.println("hotspot started");
                        System.exit(0);
                    } else if ("onTetheringFailed".equals(name)) {
                        System.out.println("hotspot failed error="
                                + (mArgs != null && mArgs.length > 0
                                        ? mArgs[0] : "?"));
                        System.exit(3);
                    }
                    return null;
                }
            };
            Object callback = Proxy.newProxyInstance(
                    TetherMain.class.getClassLoader(),
                    new Class<?>[]{cbClass}, handler);

            final Handler mainHandler = new Handler(Looper.getMainLooper());
            Executor executor = new Executor() {
                @Override
                public void execute(Runnable r) {
                    mainHandler.post(r);
                }
            };
            tm.getClass().getMethod("startTethering",
                    reqClass, Executor.class, cbClass)
                    .invoke(tm, request, executor, callback);
            System.out.println("hotspot start requested");
            // Callback teka ing main looper; timeout ben ora nggantung.
            mainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    System.out.println("hotspot start timeout");
                    System.exit(4);
                }
            }, 20000);
            Looper.loop();
        } catch (Exception e) {
            System.out.println("hotspot error: " + e);
            Throwable cause = e.getCause();
            if (cause != null) System.out.println("cause: " + cause);
            System.exit(5);
        }
    }
}
