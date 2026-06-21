package tui

import (
	"fmt"
	"net"
	"strings"
)

// ifaceKind classifies a detected network interface for display.
type ifaceKind int

const (
	ifaceWiFi ifaceKind = iota
	ifaceEthernet
	ifaceOther
)

// networkInterface describes a usable network interface through which other
// nodes might reach this registry.
type networkInterface struct {
	name string
	ip   string
	kind ifaceKind
}

// label returns the display label for this interface: a friendly kind name
// for Wi-Fi/Ethernet, or the raw interface name for anything else (e.g. a
// Tailscale or VPN interface).
func (ni networkInterface) label() string {
	switch ni.kind {
	case ifaceWiFi:
		return fmt.Sprintf("Wi-Fi  —  %s", ni.ip)
	case ifaceEthernet:
		return fmt.Sprintf("Ethernet  —  %s", ni.ip)
	default:
		return fmt.Sprintf("%s  —  %s", ni.name, ni.ip)
	}
}

// isDockerInterface reports whether name belongs to a Docker-managed virtual
// interface, which other devices on the LAN can't route to.
func isDockerInterface(name string) bool {
	if name == "docker0" || name == "virbr0" {
		return true
	}
	return strings.HasPrefix(name, "br-") || strings.HasPrefix(name, "veth")
}

// firstIPv4 returns the first non-loopback IPv4 address assigned to iface,
// or "" if it has none.
func firstIPv4(iface net.Interface) string {
	addrs, err := iface.Addrs()
	if err != nil {
		return ""
	}
	for _, addr := range addrs {
		var ip net.IP
		switch v := addr.(type) {
		case *net.IPNet:
			ip = v.IP
		case *net.IPAddr:
			ip = v.IP
		}
		if ip == nil || ip.IsLoopback() {
			continue
		}
		if ip4 := ip.To4(); ip4 != nil {
			return ip4.String()
		}
	}
	return ""
}

// classifyInterface buckets an interface name into Wi-Fi, Ethernet, or
// Other using cross-platform naming conventions: Linux predictable names
// (wlan*/wlp*/wl* for Wi-Fi, eth*/eno*/enp*/ens* for Ethernet) and Windows
// friendly names ("Wi-Fi"/"Ethernet"). macOS en* interfaces and anything
// else (e.g. Tailscale, VPN tunnels) fall into Other.
func classifyInterface(name string) ifaceKind {
	lower := strings.ToLower(name)
	switch {
	case strings.HasPrefix(lower, "wlan"), strings.HasPrefix(lower, "wlp"), strings.HasPrefix(lower, "wl"),
		strings.Contains(lower, "wi-fi"), strings.Contains(lower, "wifi"):
		return ifaceWiFi
	case strings.HasPrefix(lower, "eth"), strings.HasPrefix(lower, "eno"), strings.HasPrefix(lower, "enp"), strings.HasPrefix(lower, "ens"),
		strings.Contains(lower, "ethernet"):
		return ifaceEthernet
	default:
		return ifaceOther
	}
}

// detectNetworkInterfaces enumerates the host's active network interfaces,
// filters out loopback and Docker-managed virtual interfaces (neither is
// reachable from other devices on the LAN), and classifies the rest as
// Wi-Fi or Ethernet where possible. Classified interfaces are listed first,
// followed by any remaining interfaces with a usable IPv4 address (e.g.
// Tailscale or other VPN tunnels) under their raw interface name.
func detectNetworkInterfaces() []networkInterface {
	ifaces, err := net.Interfaces()
	if err != nil {
		return nil
	}

	var classified, other []networkInterface
	for _, iface := range ifaces {
		if iface.Flags&net.FlagLoopback != 0 || iface.Flags&net.FlagUp == 0 {
			continue
		}
		if isDockerInterface(iface.Name) {
			continue
		}

		ip := firstIPv4(iface)
		if ip == "" {
			continue
		}

		ni := networkInterface{name: iface.Name, ip: ip, kind: classifyInterface(iface.Name)}
		if ni.kind == ifaceOther {
			other = append(other, ni)
		} else {
			classified = append(classified, ni)
		}
	}

	return append(classified, other...)
}

// reachableAddressLabels returns a user-facing label per detected network
// interface (e.g. "Wi-Fi  —  192.168.1.5"), or a localhost fallback if none
// were found. There is no user-driven selection: every reachable interface
// is reported, since the registry binds to all of them.
func reachableAddressLabels() []string {
	ifaces := detectNetworkInterfaces()
	if len(ifaces) == 0 {
		return []string{"This machine  —  localhost"}
	}
	labels := make([]string, len(ifaces))
	for i, ni := range ifaces {
		labels[i] = ni.label()
	}
	return labels
}
