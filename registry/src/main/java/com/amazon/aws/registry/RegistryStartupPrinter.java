package com.amazon.aws.registry;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.net.Inet4Address;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

@Component
public class RegistryStartupPrinter implements ApplicationListener<ApplicationReadyEvent> {

    private record IfaceEntry(String url, String name, String label) {}

    // Prefix → human label. Checked in order; first match wins.
    private static final List<Map.Entry<String, String>> KNOWN = List.of(
        Map.entry("eth",        "Ethernet"),
        Map.entry("en",         "Ethernet"),
        Map.entry("wlan",       "Wi-Fi"),
        Map.entry("wlp",        "Wi-Fi"),
        Map.entry("wl",         "Wi-Fi"),
        Map.entry("tailscale",  "Tailscale"),
        Map.entry("wg",         "WireGuard"),
        Map.entry("tun",        "VPN tunnel"),
        Map.entry("tap",        "VPN tunnel"),
        Map.entry("utun",       "VPN tunnel"),
        Map.entry("docker",     "Docker"),
        Map.entry("br-",        "Docker bridge"),
        Map.entry("veth",       "Virtual Ethernet"),
        Map.entry("virbr",      "Virtual bridge")
    );

    private final Environment environment;

    public RegistryStartupPrinter(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        int port = environment.getProperty("server.port", Integer.class, 8080);

        List<IfaceEntry> known = new ArrayList<>();
        List<IfaceEntry> other = new ArrayList<>();

        try {
            for (NetworkInterface iface : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (iface.isLoopback() || !iface.isUp()) continue;
                for (var addr : Collections.list(iface.getInetAddresses())) {
                    if (!(addr instanceof Inet4Address)) continue;
                    String url = "http://" + addr.getHostAddress() + ":" + port;
                    String label = label(iface.getName());
                    var entry = new IfaceEntry(url, iface.getName(), label);
                    if (label != null) known.add(entry);
                    else other.add(entry);
                }
            }
        } catch (SocketException ignored) {
        }

        int urlWidth = Stream.concat(known.stream(), other.stream())
                .mapToInt(e -> e.url().length())
                .max().orElse(0);

        System.out.println();
        System.out.println("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
        System.out.println("Registry is running. Give one of these URLs to your nodes:");
        System.out.println();

        known.forEach(e -> System.out.printf("  %-" + urlWidth + "s    %s (%s)%n", e.url(), e.name(), e.label()));

        if (!other.isEmpty()) {
            System.out.println();
            System.out.println("  Other:");
            other.forEach(e -> System.out.printf("    %-" + urlWidth + "s    %s%n", e.url(), e.name()));
        }

        System.out.println();
        System.out.println("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
        System.out.println();
    }

    private String label(String ifaceName) {
        String name = ifaceName.toLowerCase();
        for (var entry : KNOWN) {
            if (name.startsWith(entry.getKey())) return entry.getValue();
        }
        return null;
    }
}
