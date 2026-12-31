package xraybridge

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
	"time"

	"golang.org/x/net/proxy"
)

const fixtureID = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"

func localPort(t *testing.T) int {
	t.Helper()
	l, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	port := l.Addr().(*net.TCPAddr).Port
	_ = l.Close()
	return port
}

// The server, proxy client and HTTP destination are all loopback-only. This
// checks the actual VLESS relay, local SOCKS handshake and native counters, not
// just acceptance by the configuration parser. If CI exported the Kotlin
// fixture, exercise that exact emitted config with only endpoint/port changed.
func TestVlessRelayTraffic(t *testing.T) {
	// The payload is larger than the SOCKS handshake, but small enough to fit
	// in Xray's initial buffered outbound write. Require its actual echo and
	// both counters to cover the payload, not merely count handshake bytes.
	payload := bytes.Repeat([]byte("avatar-ping-native-relay-test"), 32)
	target := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		body, err := io.ReadAll(io.LimitReader(r.Body, int64(len(payload))+1))
		if err != nil || r.Method != http.MethodPost || !bytes.Equal(body, payload) {
			http.Error(w, "unexpected relay payload", http.StatusBadRequest)
			return
		}
		_, _ = w.Write(body)
	}))
	defer target.Close()

	serverPort := localPort(t)
	// Current Xray freedom blocks private destinations for remote-proxy
	// inbounds by default. Permit only the ephemeral synthetic HTTP target,
	// never other local addresses or ports; production config is unchanged.
	targetPort := target.Listener.Addr().(*net.TCPAddr).Port
	serverJSON := fmt.Sprintf(`{"log":{"loglevel":"debug"},"inbounds":[{"listen":"127.0.0.1","port":%d,"protocol":"vless","settings":{"users":[{"id":%q}],"decryption":"none"},"streamSettings":{"network":"raw","security":"none"}}],"outbounds":[{"protocol":"freedom","settings":{"firewall":[{"action":"allow","ip":["127.0.0.1/32"],"port":"%d","network":"tcp"}]}}]}`, serverPort, fixtureID, targetPort)
	server := NewController(nil)
	if err := server.Start(serverJSON); err != nil {
		t.Fatal("start local VLESS server:", err)
	}
	defer server.Stop()

	socksPort := localPort(t)
	clientJSON := fmt.Sprintf(`{"log":{"loglevel":"debug"},"stats":{},"policy":{"system":{"statsInboundUplink":true,"statsInboundDownlink":true}},"inbounds":[{"tag":"tun-socks","listen":"127.0.0.1","port":%d,"protocol":"socks","settings":{"auth":"noauth","udp":true,"ip":"127.0.0.1"}}],"outbounds":[{"tag":"proxy","protocol":"vless","settings":{"address":"127.0.0.1","port":%d,"id":%q,"encryption":"none"},"streamSettings":{"network":"raw","security":"none"}}]}`, socksPort, serverPort, fixtureID)
	if dir := os.Getenv("XRAY_CONFIG_TEST_DIR"); dir != "" {
		raw, err := os.ReadFile(filepath.Join(dir, "vless.json"))
		if err != nil {
			t.Fatal("Android VLESS fixture:", err)
		}
		var config map[string]any
		if err := json.Unmarshal(raw, &config); err != nil {
			t.Fatal(err)
		}
		// This is synthetic loopback traffic; enable logs only in this fixture.
		config["log"] = map[string]any{"loglevel": "debug"}
		in := config["inbounds"].([]any)[0].(map[string]any)
		in["port"] = socksPort
		out := config["outbounds"].([]any)[0].(map[string]any)
		settings := out["settings"].(map[string]any)
		settings["address"] = "127.0.0.1"
		settings["port"] = serverPort
		raw, err = json.Marshal(config)
		if err != nil {
			t.Fatal(err)
		}
		clientJSON = string(raw)
	}
	client := NewController(nil)
	if err := client.Start(clientJSON); err != nil {
		t.Fatal("start local proxy:", err)
	}
	defer client.Stop()
	d, err := proxy.SOCKS5("tcp", fmt.Sprintf("127.0.0.1:%d", socksPort), nil, &net.Dialer{Timeout: 5 * time.Second})
	if err != nil {
		t.Fatal(err)
	}
	transport := &http.Transport{
		DisableKeepAlives: true,
		DialContext: func(ctx context.Context, network, addr string) (net.Conn, error) {
			return d.(proxy.ContextDialer).DialContext(ctx, network, addr)
		},
	}
	defer transport.CloseIdleConnections()
	httpClient := &http.Client{Transport: transport, Timeout: 8 * time.Second}
	response, err := httpClient.Post(target.URL, "application/octet-stream", bytes.NewReader(payload))
	if err != nil {
		t.Fatal("local HTTP did not pass through SOCKS and VLESS:", err)
	}
	body, err := io.ReadAll(response.Body)
	response.Body.Close()
	if err != nil || response.StatusCode != http.StatusOK || !bytes.Equal(body, payload) {
		t.Fatalf("relay response mismatch: HTTP %d %v", response.StatusCode, err)
	}
	totals, err := client.TrafficTotals()
	if err != nil {
		t.Fatal(err)
	}
	// Counters may be published just after a socket write completes. Permit
	// a bounded interval, but never accept missing or handshake-only totals.
	deadline := time.Now().Add(time.Second)
	for (totals.Upload < int64(len(payload)) || totals.Download < int64(len(payload))) && time.Now().Before(deadline) {
		time.Sleep(10 * time.Millisecond)
		totals, err = client.TrafficTotals()
		if err != nil {
			t.Fatal(err)
		}
	}
	if totals.Upload < int64(len(payload)) || totals.Download < int64(len(payload)) {
		t.Fatalf("relay echoed %d bytes but counters undercounted: %+v", len(payload), totals)
	}
	again, err := client.TrafficTotals()
	if err != nil || again.Upload < totals.Upload || again.Download < totals.Download {
		t.Fatalf("reading traffic counters reset them: %+v %v", again, err)
	}
}
