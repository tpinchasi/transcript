package wa

// History, on request only (FetchHistory): when the user adds someone and
// chooses how far back to bring in, their messages are asked of the phone
// then. Nothing else of the past is kept: of each chat, only its newest
// message's key (no content), since WhatsApp gives history only from a
// message it knows. The history WhatsApp sends when the app is linked is
// read for those keys, and for which chats there are; its messages aren't kept.

import (
	"context"
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"sync"
	"time"

	"go.mau.fi/whatsmeow"
	"go.mau.fi/whatsmeow/proto/waE2E"
	"go.mau.fi/whatsmeow/proto/waHistorySync"
	"go.mau.fi/whatsmeow/types"
	"go.mau.fi/whatsmeow/types/events"
)

const (
	// Messages asked for at a time (whatsmeow recommends 50).
	pageSize = 50
	// At most this many pages for one chat ("הכול" can be years).
	maxPages = 100
	// How long to wait for the phone to answer a page.
	pageWait = time.Minute
)

// A chat's newest message, by its key only.
type anchor struct {
	// The chat as WhatsApp addressed it (maybe by its hidden id, LID), and who sent it.
	Chat   string `json:"c"`
	Sender string `json:"s"`
	ID     string `json:"i"`
	FromMe bool   `json:"m,omitempty"`
	// Seconds.
	Time int64 `json:"t"`
}

var (
	anchorsMu   sync.Mutex
	anchors     = map[string]anchor{} // by chat, as message events name it
	anchorsFile string
	saveQueued  bool

	// One request at a time; its pages arrive here.
	fetchMu  sync.Mutex
	onDemand = make(chan *waHistorySync.HistorySync, 1)
)

// A chat WhatsApp told of when the app was linked (a "chats" event).
type chatInfo struct {
	Chat  string `json:"chat"`
	Name  string `json:"name"`
	Phone string `json:"phone,omitempty"`
	Group bool   `json:"group,omitempty"`
	Time  int64  `json:"time"`
}

func loadAnchors(dir string) {
	anchorsMu.Lock()
	defer anchorsMu.Unlock()
	anchorsFile = filepath.Join(dir, "anchors.json")
	if b, err := os.ReadFile(anchorsFile); err == nil {
		_ = json.Unmarshal(b, &anchors)
	}
}

func anchorOf(evt *events.Message) anchor {
	return anchor{
		Chat:   evt.Info.Chat.ToNonAD().String(),
		Sender: evt.Info.Sender.ToNonAD().String(),
		ID:     evt.Info.ID,
		FromMe: evt.Info.IsFromMe,
		Time:   evt.Info.Timestamp.Unix(),
	}
}

// noteAnchor keeps a as `chat`'s newest message, if it is; saved a little later.
func noteAnchor(chat string, a anchor) {
	anchorsMu.Lock()
	defer anchorsMu.Unlock()
	if old, ok := anchors[chat]; ok && old.Time > a.Time {
		return
	}
	anchors[chat] = a
	if !saveQueued && anchorsFile != "" {
		saveQueued = true
		time.AfterFunc(5*time.Second, saveAnchors)
	}
}

func saveAnchors() {
	anchorsMu.Lock()
	saveQueued = false
	b, err := json.Marshal(anchors)
	file := anchorsFile
	anchorsMu.Unlock()
	if err != nil || file == "" {
		return
	}
	if os.WriteFile(file+".tmp", b, 0o600) == nil {
		_ = os.Rename(file+".tmp", file)
	}
}

func forgetAnchors() {
	anchorsMu.Lock()
	defer anchorsMu.Unlock()
	anchors = map[string]anchor{}
	if anchorsFile != "" {
		_ = os.Remove(anchorsFile)
	}
}

// historyNotification: the phone sent history. An answer to FetchHistory
// goes to it; what's sent on linking is read only for its chats and their
// newest messages' keys. Statuses, names and the rest aren't downloaded.
func historyNotification(n *waE2E.HistorySyncNotification) {
	c, err := client()
	if err != nil {
		return
	}
	switch n.GetSyncType() {
	case waE2E.HistorySyncType_ON_DEMAND, waE2E.HistorySyncType_INITIAL_BOOTSTRAP, waE2E.HistorySyncType_RECENT, waE2E.HistorySyncType_FULL:
	default:
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Minute)
	defer cancel()
	data, err := c.DownloadHistorySync(ctx, n, false)
	if err != nil {
		c.Log.Warnf("history: couldn't download %s: %v", n.GetSyncType(), err)
		data = nil
	}
	if n.GetSyncType() == waE2E.HistorySyncType_ON_DEMAND {
		select {
		case onDemand <- data:
		default:
		}
		return
	}
	if data == nil {
		return
	}
	var chats []chatInfo
	for _, conv := range data.GetConversations() {
		jid, err := types.ParseJID(conv.GetID())
		if err != nil {
			continue
		}
		if jid.Server == types.GroupServer && conv.GetName() != "" {
			mu.Lock()
			groups[jid] = conv.GetName()
			mu.Unlock()
		}
		if jid.Server == types.HiddenUserServer {
			if pn, err := types.ParseJID(conv.GetPnJID()); err == nil && !pn.IsEmpty() {
				_ = c.Store.LIDs.PutLIDMapping(ctx, jid, pn)
			}
		}
		var newest *events.Message
		var newestMsg message
		for _, hm := range conv.GetMessages() {
			evt, err := c.ParseWebMessage(jid, hm.GetMessage())
			if err != nil || (newest != nil && !evt.Info.Timestamp.After(newest.Info.Timestamp)) {
				continue
			}
			if m, ok := convert(evt, liveNames{}); ok {
				newest, newestMsg = evt, m
			}
		}
		if newest == nil {
			continue
		}
		noteAnchor(newestMsg.Chat, anchorOf(newest))
		chats = append(chats, chatInfo{newestMsg.Chat, newestMsg.Name, newestMsg.Phone, newestMsg.Group, newestMsg.Time})
	}
	if len(chats) > 0 {
		emit(map[string]any{"type": "chats", "chats": chats})
	}
}

// FetchHistory asks the phone for `chat`'s messages from `since` (epoch ms)
// on, in the background: they come as "messages" events with "history":
// true, then {"type":"history_done","chat":…,"count":n}, with "error" if it
// stopped short. `chat` as message events name it. The phone must be online.
func FetchHistory(chat string, since int64) error {
	c, err := client()
	if err != nil {
		return err
	}
	anchorsMu.Lock()
	a, ok := anchors[chat]
	anchorsMu.Unlock()
	if !ok {
		return errors.New("no message of this chat seen since linking")
	}
	go fetch(c, chat, a, since)
	return nil
}

func fetch(c *whatsmeow.Client, chat string, a anchor, since int64) {
	fetchMu.Lock()
	defer fetchMu.Unlock()
	count := 0
	done := func(err error) {
		e := map[string]any{"type": "history_done", "chat": chat, "count": count}
		if err != nil {
			c.Log.Warnf("history: %v", err)
			e["error"] = err.Error()
		}
		emit(e)
	}
	jid, err := types.ParseJID(a.Chat)
	if err != nil {
		done(err)
		return
	}
	sender, _ := types.ParseJID(a.Sender)
	ctx := context.Background()
	// The newest message itself: the history asked for below is from before
	// it. It comes back as a message event, as history (handle).
	if a.Time*1000 >= since {
		if _, err := c.SendPeerMessage(ctx, c.BuildUnavailableMessageRequest(jid, sender, a.ID)); err != nil {
			c.Log.Warnf("history: couldn't ask for the newest message: %v", err)
		}
	}
	info := types.MessageInfo{
		MessageSource: types.MessageSource{Chat: jid, Sender: sender, IsFromMe: a.FromMe, IsGroup: jid.Server == types.GroupServer},
		ID:            a.ID,
		Timestamp:     time.Unix(a.Time, 0),
	}
	select {
	case <-onDemand:
	default:
	}
	for page := 0; page < maxPages; page++ {
		if _, err := c.SendPeerMessage(ctx, c.BuildHistorySyncRequest(&info, pageSize)); err != nil {
			done(err)
			return
		}
		var data *waHistorySync.HistorySync
		select {
		case data = <-onDemand:
		case <-time.After(pageWait):
			done(errors.New("the phone didn't answer"))
			return
		}
		var msgs []message
		var oldest *events.Message
		got := 0
		for _, conv := range data.GetConversations() {
			cj, err := types.ParseJID(conv.GetID())
			if err != nil {
				continue
			}
			for _, hm := range conv.GetMessages() {
				evt, err := c.ParseWebMessage(cj, hm.GetMessage())
				if err != nil {
					continue
				}
				got++
				if oldest == nil || evt.Info.Timestamp.Before(oldest.Info.Timestamp) {
					oldest = evt
				}
				if evt.Info.Timestamp.UnixMilli() < since {
					continue
				}
				if m, ok := convert(evt, liveNames{}); ok {
					msgs = append(msgs, m)
				}
			}
		}
		if len(msgs) > 0 {
			count += len(msgs)
			emit(messagesEvent{Type: "messages", History: true, Messages: msgs})
		}
		if oldest == nil || got < pageSize || oldest.Info.Timestamp.UnixMilli() < since {
			done(nil)
			return
		}
		info = oldest.Info
	}
	done(nil)
}
