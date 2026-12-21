package main

import (
	"encoding/json"
	"fmt"
	"io"
	"net"
	"os"
	"path/filepath"
	"strings"
)

func applyPendingNetwork(directory, etc string) error {
	current := filepath.Join(directory, "network.applying")
	if err := os.Rename(filepath.Join(directory, "network.pending"), current); err != nil {
		return err
	}
	defer os.Remove(current)
	file, err := os.Open(current)
	if err != nil {
		return err
	}
	defer file.Close()
	var config struct {
		Servers []string
		Mirror  string
	}
	if err := json.NewDecoder(io.LimitReader(file, 4096)).Decode(&config); err != nil {
		return err
	}
	if len(config.Servers) == 0 || len(config.Servers) > 3 {
		return fmt.Errorf("invalid resolver count")
	}
	var resolver strings.Builder
	for _, address := range config.Servers {
		ip := net.ParseIP(address)
		if ip.To4() == nil {
			return fmt.Errorf("invalid resolver address")
		}
		fmt.Fprintln(&resolver, "nameserver", ip.String())
	}
	if config.Mirror != "" && net.ParseIP(config.Mirror).To4() == nil {
		return fmt.Errorf("invalid mirror address")
	}
	hosts, err := os.ReadFile(filepath.Join(etc, "hosts"))
	if err != nil && !os.IsNotExist(err) {
		return err
	}
	var updated strings.Builder
	const marker = " # andmx-runtime-mirror"
	for _, line := range strings.SplitAfter(string(hosts), "\n") {
		if !strings.HasSuffix(strings.TrimRight(line, "\r\n"), marker) {
			updated.WriteString(line)
		}
	}
	if config.Mirror != "" {
		if updated.Len() > 0 && !strings.HasSuffix(updated.String(), "\n") {
			updated.WriteByte('\n')
		}
		fmt.Fprintln(&updated, config.Mirror+" dl-cdn.alpinelinux.org"+marker)
	}
	if err := replaceNetworkFile(etc, "resolv.conf", resolver.String()); err != nil {
		return err
	}
	if updated.String() == string(hosts) {
		return nil
	}
	return replaceNetworkFile(etc, "hosts", updated.String())
}

func replaceNetworkFile(directory, name, contents string) error {
	file, err := os.CreateTemp(directory, "."+name+"-*")
	if err != nil {
		return err
	}
	defer os.Remove(file.Name())
	if _, err = io.WriteString(file, contents); err == nil {
		err = file.Chmod(0644)
	}
	closeErr := file.Close()
	if err != nil {
		return err
	}
	if closeErr != nil {
		return closeErr
	}
	return os.Rename(file.Name(), filepath.Join(directory, name))
}
