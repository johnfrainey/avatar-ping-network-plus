package xraybridge

import (
	"errors"
	"os"
	"path/filepath"
	"sync"

	box "github.com/sagernet/sing-box/experimental/libbox"
)

// Android owns the TUN descriptor and protects outbound sockets.
type NetworkProvider interface {
	ProtectSocket(fd int64) bool
	NetworkSnapshot() string
}

type singPlatform struct {
	fd       int32
	provider NetworkProvider
	mu       sync.Mutex
	listener box.InterfaceUpdateListener
}

func (p *singPlatform) LocalDNSTransport() box.LocalDNSTransport    { return nil }
func (p *singPlatform) UsePlatformAutoDetectInterfaceControl() bool { return true }
func (p *singPlatform) AutoDetectInterfaceControl(fd int32) error {
	if !p.provider.ProtectSocket(int64(fd)) {
		return errors.New("socket protection failed")
	}
	return nil
}
func (p *singPlatform) OpenTun(_ box.TunOptions) (int32, error) { return p.fd, nil }
func (p *singPlatform) FindConnectionOwner(_ int32, _ string, _ int32, _ string, _ int32) (*box.ConnectionOwner, error) {
	return nil, errors.New("connection owner lookup unavailable")
}
func (p *singPlatform) StartDefaultInterfaceMonitor(l box.InterfaceUpdateListener) error {
	p.mu.Lock()
	p.listener = l
	p.mu.Unlock()
	p.update()
	return nil
}
func (p *singPlatform) CloseDefaultInterfaceMonitor(_ box.InterfaceUpdateListener) error {
	p.mu.Lock()
	p.listener = nil
	p.mu.Unlock()
	return nil
}
func (p *singPlatform) update() {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.listener == nil {
		return
	}
	s := readSnapshot(p.provider.NetworkSnapshot())
	p.listener.UpdateDefaultInterface(s.DefaultName, s.DefaultIndex, s.Metered, false)
}
func (p *singPlatform) GetInterfaces() (box.NetworkInterfaceIterator, error) {
	return &interfaceIterator{items: readSnapshot(p.provider.NetworkSnapshot()).Interfaces}, nil
}
func (p *singPlatform) UnderNetworkExtension() bool                { return false }
func (p *singPlatform) UnderAppStore() bool                        { return false }
func (p *singPlatform) IncludeAllNetworks() bool                   { return false }
func (p *singPlatform) ReadWIFIState() *box.WIFIState              { return nil }
func (p *singPlatform) ClearDNSCache()                             {}
func (p *singPlatform) SendNotification(_ *box.Notification) error { return nil }
func (p *singPlatform) CancelNotification(_ string, _ int32) error { return nil }
func (p *singPlatform) StartNeighborMonitor(_ box.NeighborUpdateListener) error {
	return errors.New("unsupported")
}
func (p *singPlatform) CloseNeighborMonitor(_ box.NeighborUpdateListener) error { return nil }
func (p *singPlatform) RegisterMyInterface(_ string)                            {}
func (p *singPlatform) UsePlatformShell() bool                                  { return false }
func (p *singPlatform) CheckPlatformShell() error                               { return errors.New("unsupported") }
func (p *singPlatform) OpenShellSession(_ *box.PlatformUser, _ string, _ box.StringIterator, _ string, _, _ int32) (box.ShellSession, error) {
	return nil, errors.New("unsupported")
}
func (p *singPlatform) LookupUser(_ string) (*box.PlatformUser, error) {
	return nil, errors.New("unsupported")
}
func (p *singPlatform) LookupSFTPServer() (string, error)     { return "", errors.New("unsupported") }
func (p *singPlatform) ReadSystemSSHHostKey() (string, error) { return "", errors.New("unsupported") }
func (p *singPlatform) TailscaleHostname() string             { return "" }
func (p *singPlatform) UsePlatformBridge() bool               { return false }
func (p *singPlatform) CreateBridge(_ *box.BridgeOptions) (box.BridgeSession, error) {
	return nil, errors.New("unsupported")
}

type silentHandler struct{}

func (*silentHandler) ServiceStop() error   { return nil }
func (*silentHandler) ServiceReload() error { return nil }
func (*silentHandler) GetSystemProxyStatus() (*box.SystemProxyStatus, error) {
	return &box.SystemProxyStatus{}, nil
}
func (*silentHandler) SetSystemProxyEnabled(_ bool) error { return errors.New("unsupported") }
func (*silentHandler) TriggerNativeCrash() error          { return errors.New("unsupported") }
func (*silentHandler) WriteDebugMessage(_ string)         {}
func (*silentHandler) ConnectSSHAgent() (int32, error)    { return -1, errors.New("unsupported") }

type SingController struct {
	mu        sync.Mutex
	server    *box.CommandServer
	platform  *singPlatform
	directory string
}

var singSetup sync.Once
var singSetupErr error

func NewSingController(directory string) (*SingController, error) {
	singSetup.Do(func() {
		singSetupErr = box.Setup(&box.SetupOptions{
			BasePath: directory, WorkingPath: directory, TempPath: filepath.Join(directory, "tmp"),
			CrashReportSource: "avatar", LogMaxLines: 0,
		})
	})
	if singSetupErr != nil {
		return nil, singSetupErr
	}
	return &SingController{directory: directory}, nil
}

func (c *SingController) Start(config string, fd int32, provider NetworkProvider) error {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.server != nil || fd < 0 || provider == nil {
		return errors.New("invalid session")
	}
	p := &singPlatform{fd: fd, provider: provider}
	server, err := box.NewCommandServer(&silentHandler{}, p)
	if err != nil {
		return err
	}
	// The upstream helper writes a configuration snapshot. Remove it immediately.
	err = server.StartOrReloadService(config, &box.OverrideOptions{})
	_ = os.Remove(filepath.Join(c.directory, "configuration.json"))
	if err != nil {
		server.Close()
		return err
	}
	c.server, c.platform = server, p
	return nil
}
// TrafficTotals is the cumulative traffic manager for the active sing-box
// service. It is created by libbox's StartedService platform log writer;
// no management listener or Clash API is needed.
func (c *SingController) TrafficTotals() (*TrafficTotals, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.server == nil {
		return nil, errors.New("traffic counters unavailable")
	}
	instance := c.server.Instance()
	if instance == nil || instance.TrafficManager() == nil {
		return nil, errors.New("traffic counters unavailable")
	}
	up, down := instance.TrafficManager().Total()
	return &TrafficTotals{Upload: up, Download: down}, nil
}

func (c *SingController) UpdateNetwork() {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.platform != nil {
		c.platform.update()
	}
}
func (c *SingController) Stop() {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.server != nil {
		_ = c.server.CloseService()
		c.server.Close()
		c.server, c.platform = nil, nil
	}
}
