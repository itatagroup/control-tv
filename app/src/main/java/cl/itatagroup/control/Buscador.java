package cl.itatagroup.control;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Encuentra las teles que se anuncian en la red local (mDNS). Avisa en el hilo de la interfaz. */
final class Buscador {
    private static final String SERVICIO = "_androidtvremote2._tcp.";

    private final NsdManager nsd;
    private final Runnable alCambiar;
    private final Handler interfaz = new Handler(Looper.getMainLooper());
    private final ArrayDeque<NsdServiceInfo> pendientes = new ArrayDeque<>();
    private boolean resolviendo;
    private NsdManager.DiscoveryListener busqueda;
    /** Nombre → IP. */
    final Map<String, String> encontradas = new LinkedHashMap<>();

    Buscador(Context c, Runnable alCambiar) {
        nsd = c.getSystemService(NsdManager.class);
        this.alCambiar = alCambiar;
    }

    void empezar() {
        encontradas.clear();
        busqueda = new NsdManager.DiscoveryListener() {
            @Override public void onServiceFound(NsdServiceInfo s) {
                interfaz.post(() -> {
                    if (busqueda != this) return;
                    pendientes.add(s);
                    resolver();
                });
            }

            @Override public void onServiceLost(NsdServiceInfo s) { }
            @Override public void onDiscoveryStarted(String t) { }
            @Override public void onDiscoveryStopped(String t) { }
            @Override public void onStartDiscoveryFailed(String t, int e) {
                interfaz.post(() -> {
                    if (busqueda == this) busqueda = null;
                });
            }
            @Override public void onStopDiscoveryFailed(String t, int e) { }
        };
        nsd.discoverServices(SERVICIO, NsdManager.PROTOCOL_DNS_SD, busqueda);
    }

    void parar() {
        pendientes.clear();
        if (busqueda == null) return;
        try {
            nsd.stopServiceDiscovery(busqueda);
        } catch (IllegalArgumentException e) {
            // No alcanzó a empezar.
        }
        busqueda = null;
    }

    /** Android resuelve de a uno: pedir dos a la vez falla. */
    private void resolver() {
        if (resolviendo || pendientes.isEmpty()) return;
        resolviendo = true;
        nsd.resolveService(pendientes.poll(), new NsdManager.ResolveListener() {
            @Override public void onResolveFailed(NsdServiceInfo s, int e) {
                interfaz.post(() -> terminar(null));
            }

            @Override public void onServiceResolved(NsdServiceInfo s) {
                interfaz.post(() -> terminar(s));
            }
        });
    }

    private static String ipv4(NsdServiceInfo s) {
        List<InetAddress> direcciones = Build.VERSION.SDK_INT >= 34
                ? s.getHostAddresses() : Collections.singletonList(s.getHost());
        for (InetAddress d : direcciones) if (d instanceof Inet4Address) return d.getHostAddress();
        return null;
    }

    private void terminar(NsdServiceInfo s) {
        resolviendo = false;
        String ip = s == null ? null : ipv4(s);
        if (busqueda != null && ip != null) {
            encontradas.put(s.getServiceName(), ip);
            alCambiar.run();
        }
        resolver();
    }
}
