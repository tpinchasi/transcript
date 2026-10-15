package wa

import (
	"bytes"
	"context"
	"testing"

	"go.mau.fi/whatsmeow/proto/waAdv"
	"go.mau.fi/whatsmeow/types"
)

type noEvents struct{}

func (noEvents) Event(string) {}

// Unlinked (whatsmeow deletes the session), linking again gets a new
// session, not the deleted one ("invalid use of deleted device").
func TestFreshAfterUnlink(t *testing.T) {
	if err := Open(t.TempDir(), noEvents{}); err != nil {
		t.Fatal(err)
	}
	defer func() { mu.Lock(); cli = nil; mu.Unlock() }()
	ctx := context.Background()
	old := cli.Store
	// As if linked, then unlinked.
	old.ID = &types.JID{User: "972500000000", Device: 7, Server: types.DefaultUserServer}
	old.Account = &waAdv.ADVSignedDeviceIdentity{Details: []byte{1}, AccountSignature: make([]byte, 64), AccountSignatureKey: make([]byte, 32), DeviceSignature: make([]byte, 64)}
	if err := container.PutDevice(ctx, old); err != nil {
		t.Fatal(err)
	}
	if err := old.Delete(ctx); err != nil {
		t.Fatal(err)
	}
	c, err := fresh()
	if err != nil {
		t.Fatal(err)
	}
	if c.Store.Deleted || c.Store == old {
		t.Fatal("still the deleted session")
	}
	if bytes.Equal(c.Store.NoiseKey.Priv[:], old.NoiseKey.Priv[:]) {
		t.Fatal("same keys")
	}
	// Not deleted: the same one.
	again, _ := fresh()
	if again != c {
		t.Fatal("replaced a good session")
	}
}
