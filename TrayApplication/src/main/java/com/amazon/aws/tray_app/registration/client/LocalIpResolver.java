package com.amazon.aws.tray_app.registration.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.Inet4Address;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Collections;

/**
 * Resolves the IPv4 address this node advertises to the registry.
 */
@Component
public class LocalIpResolver {

    private static final Logger log = LoggerFactory.getLogger(LocalIpResolver.class);

    private final String advertisedIp;

    // TODO: IP persistence via Preferences API or any other clean way like a central config file
    //  is deferred until GUI settings screen is built.
    //  application.properties is a temporary stand-in. Do not over-engineer this in review.
    public LocalIpResolver(@Value("${node.ip:}") String advertisedIp) {
        this.advertisedIp = advertisedIp;
    }

    public String resolve() {
        if (!advertisedIp.isBlank()) {
            log.info("Node IP: {} (configured)", advertisedIp);
            return advertisedIp;
        }

        try {
            for (NetworkInterface iface : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (iface.isLoopback() || !iface.isUp()) continue;
                for (var addr : Collections.list(iface.getInetAddresses())) {
                    if (addr instanceof Inet4Address) {
                        log.info("Node IP: {} ({})", addr.getHostAddress(), iface.getName());
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (SocketException e) {
            log.warn("Failed to enumerate network interfaces", e);
        }

        log.warn("No non-loopback IPv4 found, set node.ip in application.properties to override");
        return "127.0.0.1";
    }
}
