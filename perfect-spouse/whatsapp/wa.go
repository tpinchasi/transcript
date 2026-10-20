// Package wa links IFocus (Perfect Spouse) to the user's WhatsApp as a linked device
// (like WhatsApp Web), with whatsmeow, so the app gets every message — the
// user's own too, muted chats too, with voice messages and pictures. It's
// bound for Android with gomobile (build.sh); the app's side is WhatsAppLink.kt.
//
// The API is small and stringly typed, to bind cleanly: what happens comes
// to Events as JSON (see the event types in events.go). Nothing here sends
// messages, read receipts or "online": the phone keeps notifying as before.
// The past is asked for only when the user wants it (FetchHistory, history.go).
package wa

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	_ "github.com/mattn/go-sqlite3"
	"go.mau.fi/whatsmeow"
	"go.mau.fi/whatsmeow/proto/waCompanionReg"
	"go.mau.fi/whatsmeow/store"
	"go.mau.fi/whatsmeow/store/sqlstore"
	"go.mau.fi/whatsmeow/types"
	"go.mau.fi/whatsmeow/types/events"
	waLog "go.mau.fi/whatsmeow/util/log"
)

// Events receives what happens, one JSON object at a time. Called from Go's
// threads, one event at a time.
type Events interface {
	Event(json string)
}

var (
	mu        sync.Mutex
	cli       *whatsmeow.Client
	container *sqlstore.Container
	groups    = map[types.JID]string{}

	// Where events go: its own lock, as whatsmeow logs (through emit) while mu is held.
	outMu sync.Mutex
	out   Events

	// Pairing: the websocket is ready for a pairing code once it has sent QR codes.
	qrReady = make(chan struct{}, 1)
)

// Open opens the app's WhatsApp session in dir (created if needed). It
// doesn't connect: call Connect, or PairCode to link.
func Open(dir string, events Events) error {
	mu.Lock()
	defer mu.Unlock()
	setOut(events)
	if cli != nil {
		return nil
	}
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return err
	}
	loadAnchors(dir)
	ctx := context.Background()
	log := logger{"whatsmeow"}
	address := "file:" + filepath.Join(dir, "whatsapp.db") + "?_foreign_keys=on&_journal_mode=WAL&_busy_timeout=5000"
	c, err := sqlstore.New(ctx, "sqlite3", address, log)
	if err != nil {
		return fmt.Errorf("opening the session: %w", err)
	}
	device, err := c.GetFirstDevice(ctx)
	if err != nil {
		return fmt.Errorf("reading the session: %w", err)
	}
	container = c
	cli = newClient(device)
	return nil
}

func newClient(device *store.Device) *whatsmeow.Client {
	setDeviceProps()
	c := whatsmeow.NewClient(device, logger{"whatsmeow"})
	// History: downloaded only as needed (historyNotification), not kept.
	c.ManualHistorySyncDownload = true
	verbose.Store(device.ID == nil)
	c.AddEventHandler(handle)
	return c
}

// fresh is the client to link with: once unlinked (by the app, or from the
// phone's Linked devices), whatsmeow deletes the session and everything on
// it fails ("invalid use of deleted device": linking again failed until the
// app was restarted, 15.10.2026), so a new one, with new keys.
func fresh() (*whatsmeow.Client, error) {
	mu.Lock()
	defer mu.Unlock()
	if cli == nil {
		return nil, errors.New("not open")
	}
	if cli.Store.Deleted {
		cli.RemoveEventHandlers()
		cli.Disconnect()
		cli = newClient(container.NewDevice())
	}
	return cli, nil
}

func setOut(e Events) {
	outMu.Lock()
	out = e
	outMu.Unlock()
}

// verbose: everything whatsmeow logs goes to the app's log, to see why
// linking fails; on while not linked (no messages yet, nothing private).
var verbose atomic.Bool

// logger sends whatsmeow's log to the app (a "log" event), to logcat:
// warnings and errors always, the rest while verbose.
type logger struct{ module string }

func (l logger) log(level, msg string, args ...any) {
	emit(map[string]any{"type": "log", "level": level, "text": l.module + ": " + fmt.Sprintf(msg, args...)})
}
func (l logger) Errorf(msg string, args ...any) { l.log("E", msg, args...) }
func (l logger) Warnf(msg string, args ...any)  { l.log("W", msg, args...) }
func (l logger) Infof(msg string, args ...any) {
	if verbose.Load() {
		l.log("I", msg, args...)
	}
}
func (l logger) Debugf(msg string, args ...any) {
	if verbose.Load() {
		l.log("D", msg, args...)
	}
}
func (l logger) Sub(module string) waLog.Logger { return logger{l.module + "/" + module} }

// How the app appears in WhatsApp's "Linked devices".
func setDeviceProps() {
	store.SetOSInfo("IFocus", [3]uint32{0, 1, 0})
	store.DeviceProps.PlatformType = waCompanionReg.DeviceProps_CHROME.Enum()
}

func client() (*whatsmeow.Client, error) {
	mu.Lock()
	defer mu.Unlock()
	if cli == nil {
		return nil, errors.New("not open")
	}
	return cli, nil
}

// Linked tells whether there's a session (the app was linked, and not unlinked since).
func Linked() bool {
	c, err := client()
	return err == nil && c.Store.ID != nil
}

// Phone is the linked account's number (digits, international), or "".
func Phone() string {
	c, err := client()
	if err != nil || c.Store.ID == nil {
		return ""
	}
	return c.Store.ID.User
}

// Connected tells whether the connection to WhatsApp is up.
func Connected() bool {
	c, err := client()
	return err == nil && c.IsConnected() && c.IsLoggedIn()
}

// Connect connects, if linked and not connected already. It returns once
// connected; it reconnects by itself after that, until Disconnect.
func Connect() error {
	c, err := client()
	if err != nil {
		return err
	}
	if c.Store.ID == nil {
		return errors.New("not linked")
	}
	if c.IsConnected() {
		return nil
	}
	err = c.Connect()
	if errors.Is(err, whatsmeow.ErrAlreadyConnected) {
		return nil
	}
	return err
}

// Disconnect closes the connection (the session stays; Connect again later).
func Disconnect() {
	if c, err := client(); err == nil {
		c.Disconnect()
	}
}

// PairCode starts linking: it returns the code the user types in WhatsApp
// (Linked devices → Link a device → Link with phone number instead), and
// WhatsApp shows a notification that leads there. phone: the account's
// number, international ("972501234567"). "linked" follows when done; the
// code is good for about two minutes.
func PairCode(phone string) (string, error) {
	c, err := fresh()
	if err != nil {
		return "", err
	}
	if c.Store.ID != nil {
		return "", errors.New("already linked")
	}
	verbose.Store(true)
	c.Disconnect()
	select {
	case <-qrReady:
	default:
	}
	c.Log.Infof("pairing: connecting")
	if err := c.Connect(); err != nil {
		return "", fmt.Errorf("connecting: %w", err)
	}
	select {
	case <-qrReady:
	case <-time.After(30 * time.Second):
		c.Disconnect()
		return "", errors.New("WhatsApp didn't answer")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	c.Log.Infof("pairing: asking for a code for a %d-digit number", len(phone))
	code, err := c.PairPhone(ctx, phone, true, whatsmeow.PairClientChrome, "Chrome (Linux)")
	if err != nil {
		c.Log.Errorf("pairing: no code: %v", err)
	} else {
		c.Log.Infof("pairing: code issued; waiting for it to be typed in WhatsApp")
	}
	return code, err
}

// Unlink removes the app from WhatsApp's linked devices and forgets the session.
func Unlink() error {
	c, err := client()
	if err != nil {
		return err
	}
	if c.Store.ID == nil {
		return nil
	}
	forgetAnchors()
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	if c.IsConnected() {
		if err := c.Logout(ctx); err == nil {
			return nil
		}
	}
	// Offline (or WhatsApp didn't answer): forget it here; WhatsApp drops
	// linked devices that don't connect for a while.
	c.Disconnect()
	return c.Store.Delete(ctx)
}

// Download saves a message's voice message, picture or document (its
// "media" from a message event) to path. An error starting with "gone:"
// means WhatsApp doesn't have it any more; others may pass (try again).
func Download(media string, path string) error {
	c, err := client()
	if err != nil {
		return err
	}
	m, err := decodeMedia(media)
	if err != nil {
		return fmt.Errorf("gone: %w", err)
	}
	part := path + ".part"
	f, err := os.Create(part)
	if err != nil {
		return err
	}
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Minute)
	defer cancel()
	key := m.Key
	if m.Enc == nil {
		key = nil
	}
	err = c.DownloadMediaWithPathToFile(ctx, m.Path, m.Enc, m.SHA, key, whatsmeow.MediaType(m.Type), "", false, f)
	f.Close()
	if err != nil {
		os.Remove(part)
		if errors.Is(err, whatsmeow.ErrMediaDownloadFailedWith403) || errors.Is(err, whatsmeow.ErrMediaDownloadFailedWith404) ||
			errors.Is(err, whatsmeow.ErrMediaDownloadFailedWith410) || errors.Is(err, whatsmeow.ErrInvalidMediaSHA256) {
			return fmt.Errorf("gone: %w", err)
		}
		return err
	}
	return os.Rename(part, path)
}

func emit(v any) {
	outMu.Lock()
	e := out
	outMu.Unlock()
	if e == nil {
		return
	}
	b, err := json.Marshal(v)
	if err != nil {
		return
	}
	e.Event(string(b))
}

func handle(raw any) {
	switch evt := raw.(type) {
	case *events.QR:
		select {
		case qrReady <- struct{}{}:
		default:
		}
	case *events.PairSuccess:
		verbose.Store(false)
		emit(map[string]any{"type": "linked", "phone": evt.ID.User})
	case *events.PairError:
		emit(map[string]any{"type": "pair_error", "error": evt.Error.Error()})
	case *events.Connected:
		// Not "online": that would stop the phone's notifications (and
		// the app wakes the connection from them).
		if c, err := client(); err == nil {
			go c.SendPresence(context.Background(), types.PresenceUnavailable)
		}
		emit(map[string]any{"type": "connected"})
	case *events.Disconnected:
		emit(map[string]any{"type": "disconnected"})
	case *events.LoggedOut:
		emit(map[string]any{"type": "logged_out", "reason": evt.Reason.String()})
	case *events.StreamReplaced:
		emit(map[string]any{"type": "replaced"})
	case *events.TemporaryBan:
		emit(map[string]any{"type": "banned", "until": time.Now().Add(evt.Expire).UnixMilli()})
	case *events.ClientOutdated:
		emit(map[string]any{"type": "outdated"})
	case *events.OfflineSyncCompleted:
		emit(map[string]any{"type": "offline_done"})
	case *events.GroupInfo:
		if evt.Name != nil {
			mu.Lock()
			groups[evt.JID] = evt.Name.Name
			mu.Unlock()
		}
	case *events.Message:
		if n := evt.Message.GetProtocolMessage().GetHistorySyncNotification(); n != nil {
			if evt.Info.IsFromMe {
				go historyNotification(n)
			}
			return
		}
		if m, ok := convert(evt, liveNames{}); ok {
			noteAnchor(m.Chat, anchorOf(evt))
			// A message asked of the phone (FetchHistory's newest) is history.
			emit(messagesEvent{Type: "messages", History: evt.UnavailableRequestID != "", Messages: []message{m}})
		}
	}
}

// liveNames names chats and people from the session's store: contacts as
// saved on the phone, else the name they gave WhatsApp, else their number.
type liveNames struct{}

func (liveNames) number(jid types.JID) types.JID {
	if jid.Server != types.HiddenUserServer {
		return jid
	}
	c, err := client()
	if err != nil {
		return jid
	}
	if pn, err := c.Store.LIDs.GetPNForLID(context.Background(), jid); err == nil && !pn.IsEmpty() {
		return pn
	}
	return jid
}

func (n liveNames) contact(jid types.JID) types.ContactInfo {
	c, err := client()
	if err != nil {
		return types.ContactInfo{}
	}
	ctx := context.Background()
	for _, j := range []types.JID{n.number(jid), jid} {
		if info, err := c.Store.Contacts.GetContact(ctx, j); err == nil && info.Found {
			return info
		}
	}
	return types.ContactInfo{}
}

func (n liveNames) chat(jid types.JID) (name, phone string) {
	if jid.Server == types.GroupServer {
		mu.Lock()
		name = groups[jid]
		c := cli
		mu.Unlock()
		if name == "" && c != nil {
			ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
			defer cancel()
			if info, err := c.GetGroupInfo(ctx, jid); err == nil {
				name = info.Name
				mu.Lock()
				groups[jid] = name
				mu.Unlock()
			}
		}
		return name, ""
	}
	pn := n.number(jid)
	if pn.Server == types.DefaultUserServer {
		phone = pn.User
	}
	info := n.contact(jid)
	switch {
	case info.FullName != "":
		return info.FullName, phone
	case phone != "":
		return "+" + phone, phone
	case info.PushName != "":
		return info.PushName, phone
	}
	return info.BusinessName, phone
}

func (n liveNames) person(jid types.JID, pushName string) string {
	info := n.contact(jid)
	switch {
	case info.FullName != "":
		return info.FullName
	case pushName != "":
		return pushName
	case info.PushName != "":
		return info.PushName
	}
	if pn := n.number(jid); pn.Server == types.DefaultUserServer {
		return "+" + pn.User
	}
	return strings.TrimSpace(info.BusinessName)
}

func (liveNames) me(jid types.JID) bool {
	c, err := client()
	if err != nil || c.Store.ID == nil {
		return false
	}
	u := jid.ToNonAD()
	return u.User == c.Store.ID.User || (c.Store.LID.User != "" && u.User == c.Store.LID.User)
}
