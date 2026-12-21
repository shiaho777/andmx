package main

import (
	"os"
	"path/filepath"
	"testing"
)

func TestNetworkRefresh(t *testing.T) {
	control, etc := t.TempDir(), t.TempDir()
	write := func(path, data string) {
		t.Helper()
		if err := os.WriteFile(path, []byte(data), 0644); err != nil {
			t.Fatal(err)
		}
	}
	check := func(name, want string) {
		t.Helper()
		data, err := os.ReadFile(filepath.Join(etc, name))
		if err != nil || string(data) != want {
			t.Fatalf("%s: %q, %v", name, data, err)
		}
	}
	const custom = "127.0.0.1 localhost\n10.0.0.1 project.local\n"
	write(filepath.Join(etc, "hosts"), custom)
	pending := filepath.Join(control, "network.pending")
	write(pending, `{"servers":["192.0.2.1","192.0.2.2"],"mirror":"192.0.2.3"}`)
	if err := applyPendingNetwork(control, etc); err != nil {
		t.Fatal(err)
	}
	check("hosts", custom+"192.0.2.3 dl-cdn.alpinelinux.org # andmx-runtime-mirror\n")
	check("resolv.conf", "nameserver 192.0.2.1\nnameserver 192.0.2.2\n")
	write(pending, `{"servers":["192.0.2.4"],"mirror":""}`)
	if err := applyPendingNetwork(control, etc); err != nil {
		t.Fatal(err)
	}
	check("hosts", custom)
	for _, invalid := range []string{`{"servers":[]}`, `{"servers":["invalid"]}`, `{"servers":["192.0.2.5"],"mirror":"not an IP"}`} {
		write(pending, invalid)
		if err := applyPendingNetwork(control, etc); err == nil {
			t.Fatal("invalid update succeeded")
		}
		check("resolv.conf", "nameserver 192.0.2.4\n")
		check("hosts", custom)
	}
}
