package xraybridge

import (
	"os"
	"path/filepath"
	"testing"
)

// Validate the JSON emitted by the Android Kotlin tests against the exact core
// shipped in the AAR, not a mocked parser or a hand-written replacement.
func TestAndroidGeneratedXrayConfigs(t *testing.T) {
	dir := os.Getenv("XRAY_CONFIG_TEST_DIR")
	if dir == "" {
		t.Skip("Android generated configuration fixtures not requested")
	}
	for _, name := range []string{"vless", "vless-reality", "vmess", "trojan", "shadowsocks", "vless-xhttp"} {
		t.Run(name, func(t *testing.T) {
			config, err := os.ReadFile(filepath.Join(dir, name+".json"))
			if err != nil {
				t.Fatal("missing Android-generated test fixture:", err)
			}
			if err := ValidateConfig(string(config)); err != nil {
				t.Fatal("pinned Xray rejected synthetic fixture:", err)
			}
		})
	}
}
