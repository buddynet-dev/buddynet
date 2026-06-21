package driver

import (
	"context"
	"fmt"
	"net"
	"strings"
	"time"
)

// TCPPortChecker determines whether a TCP port is bindable on the host.
type TCPPortChecker struct{}

var _ PortChecker = TCPPortChecker{}

func (TCPPortChecker) Check(ctx context.Context, port int) (bool, error) {
	if _, ok := ctx.Deadline(); !ok {
		var cancel context.CancelFunc
		ctx, cancel = context.WithTimeout(ctx, 5*time.Second)
		defer cancel()
	}

	lc := net.ListenConfig{}
	ln, err := lc.Listen(ctx, "tcp", fmt.Sprintf(":%d", port))
	if err != nil {
		if ctx.Err() != nil {
			return false, ctx.Err()
		}
		if isAddrInUse(err) {
			return false, nil
		}
		return false, err
	}
	ln.Close()
	return true, nil
}

func isAddrInUse(err error) bool {
	// Use string matching for cross-platform compatibility.
	// Unix: "address already in use", Windows: "Only one usage of each socket address".
	msg := err.Error()
	return strings.Contains(msg, "address already in use") ||
		strings.Contains(msg, "Only one usage of each socket address")
}
