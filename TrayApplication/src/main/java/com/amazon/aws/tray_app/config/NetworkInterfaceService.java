package com.amazon.aws.tray_app.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.Inet4Address;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * Enumerates network interfaces in the shape used by settings and node registration.
 */
@Component
public class NetworkInterfaceService {

    private static final Logger log = LoggerFactory.getLogger(NetworkInterfaceService.class);

    public List<NetworkInterfaceInfo> listIpv4Interfaces() {
        List<NetworkInterfaceInfo> result = new ArrayList<>();
        try {
            var interfaces = NetworkInterface.getNetworkInterfaces();
            if (interfaces == null) {
                return result;
            }
            for (NetworkInterface iface : Collections.list(interfaces)) {
                if (!isUsable(iface)) continue;
                for (var addr : Collections.list(iface.getInetAddresses())) {
                    if (addr instanceof Inet4Address) {
                        result.add(new NetworkInterfaceInfo(
                                iface.getName(),
                                displayName(iface),
                                addr.getHostAddress()
                        ));
                    }
                }
            }
        } catch (SocketException e) {
            log.warn("Failed to enumerate network interfaces", e);
        }
        return result;
    }

    public Optional<String> resolveIpv4Address(String interfaceName) {
        if (interfaceName == null || interfaceName.isBlank()) {
            return Optional.empty();
        }

        try {
            NetworkInterface iface = NetworkInterface.getByName(interfaceName);
            if (iface == null || !isUsable(iface)) {
                return Optional.empty();
            }
            for (var addr : Collections.list(iface.getInetAddresses())) {
                if (addr instanceof Inet4Address) {
                    return Optional.of(addr.getHostAddress());
                }
            }
        } catch (SocketException e) {
            log.warn("Failed to resolve IPv4 for network interface {}", interfaceName, e);
        }
        return Optional.empty();
    }

    private boolean isUsable(NetworkInterface iface) throws SocketException {
        return !iface.isLoopback() && iface.isUp();
    }

    private String displayName(NetworkInterface iface) {
        return iface.getDisplayName() != null ? iface.getDisplayName() : iface.getName();
    }
}
