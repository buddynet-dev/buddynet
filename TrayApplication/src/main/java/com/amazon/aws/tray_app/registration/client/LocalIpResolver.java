package com.amazon.aws.tray_app.registration.client;

import com.amazon.aws.tray_app.config.NetworkInterfaceService;
import com.amazon.aws.tray_app.config.NodeProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Resolves the IPv4 address this node advertises to the registry.
 */
@Component
public class LocalIpResolver {

    private static final Logger log = LoggerFactory.getLogger(LocalIpResolver.class);

    private final String interfaceName;
    private final NetworkInterfaceService networkInterfaceService;

    @Autowired
    public LocalIpResolver(NodeProperties nodeProperties,
                           NetworkInterfaceService networkInterfaceService) {
        this(nodeProperties.nodeInterface(), networkInterfaceService);
    }

    LocalIpResolver(String interfaceName, NetworkInterfaceService networkInterfaceService) {
        this.interfaceName = interfaceName;
        this.networkInterfaceService = networkInterfaceService;
    }

    public String resolve() {
        if (!interfaceName.isBlank()) {
            String resolved = networkInterfaceService.resolveIpv4Address(interfaceName).orElse(null);
            if (resolved != null) {
                log.info("Node IP: {} ({})", resolved, interfaceName);
                return resolved;
            }
            log.warn("Configured node.interface={} was not found or has no usable IPv4 address", interfaceName);
        }

        for (var iface : networkInterfaceService.listIpv4Interfaces()) {
            log.info("Node IP: {} ({})", iface.ip(), iface.name());
            return iface.ip();
        }

        log.warn("No non-loopback IPv4 found, set node.interface in application.properties to override");
        return "127.0.0.1";
    }
}
