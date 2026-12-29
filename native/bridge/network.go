package xraybridge

import (
	"encoding/json"
	box "github.com/sagernet/sing-box/experimental/libbox"
)

type snapshot struct {
	DefaultName  string
	DefaultIndex int32
	Metered      bool
	Interfaces   []interfaceInfo
}
type interfaceInfo struct {
	Index     int32
	MTU       int32
	Name      string
	Addresses []string
	Flags     int32
	Type      int32
	DNS       []string
	Gateway   []string
	Metered   bool
}

func readSnapshot(raw string) snapshot {
	var s snapshot
	s.DefaultIndex = -1
	_ = json.Unmarshal([]byte(raw), &s)
	return s
}

type stringsIterator struct{ values []string }

func (s *stringsIterator) Len() int32    { return int32(len(s.values)) }
func (s *stringsIterator) HasNext() bool { return len(s.values) > 0 }
func (s *stringsIterator) Next() string {
	if len(s.values) == 0 {
		return ""
	}
	v := s.values[0]
	s.values = s.values[1:]
	return v
}

type interfaceIterator struct{ items []interfaceInfo }

func (i *interfaceIterator) HasNext() bool { return len(i.items) > 0 }
func (i *interfaceIterator) Next() *box.NetworkInterface {
	if len(i.items) == 0 {
		return nil
	}
	v := i.items[0]
	i.items = i.items[1:]
	return &box.NetworkInterface{Index: v.Index, MTU: v.MTU, Name: v.Name, Flags: v.Flags, Type: v.Type,
		Addresses: &stringsIterator{v.Addresses}, DNSServer: &stringsIterator{v.DNS},
		Gateway: &stringsIterator{v.Gateway}, Metered: v.Metered}
}
