package xraybridge

import "testing"

func TestSnapshot(t *testing.T) {
	s := readSnapshot(`{"DefaultName":"wlan0","DefaultIndex":4,"Interfaces":[{"Index":4,"Name":"wlan0","Addresses":["192.0.2.2/24"]}]}`)
	if s.DefaultIndex != 4 || len(s.Interfaces) != 1 {
		t.Fatal("invalid snapshot")
	}
	it := &interfaceIterator{items: s.Interfaces}
	iface := it.Next()
	if iface.Name != "wlan0" || iface.Addresses.Next() != "192.0.2.2/24" || it.HasNext() {
		t.Fatal("invalid iterator")
	}
	if readSnapshot("invalid").DefaultIndex != -1 {
		t.Fatal("invalid default")
	}
}
