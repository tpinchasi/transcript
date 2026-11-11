package wa

// The events, as JSON:
//
//	{"type":"linked","phone":"972501234567"}   linking done (PairCode)
//	{"type":"pair_error","error":"…"}
//	{"type":"connected"} / {"type":"disconnected"}
//	{"type":"offline_done"}                    what came while offline is in
//	{"type":"logged_out","reason":"…"}         WhatsApp unlinked the app
//	{"type":"replaced"} / {"type":"outdated"} / {"type":"banned","until":ms}
//	{"type":"messages","history":false,"messages":[message…]}
//	{"type":"chats","chats":[{"chat","name","phone","group","time"}…]}   chats there are (on linking)
//	{"type":"history_done","chat":"…","count":n,"error":"…"}   FetchHistory finished
//	{"type":"log","level":"E|W|I|D","text":"…"}   whatsmeow's log (logger)
//
// "history": asked for (FetchHistory), from before; not new.

import (
	"encoding/base64"
	"encoding/json"
	"errors"
	"strings"
	"time"

	"go.mau.fi/whatsmeow"
	"go.mau.fi/whatsmeow/proto/waE2E"
	"go.mau.fi/whatsmeow/types"
	"go.mau.fi/whatsmeow/types/events"
)

type messagesEvent struct {
	Type     string    `json:"type"`
	History  bool      `json:"history"`
	Messages []message `json:"messages"`
}

// A message, as the app keeps it.
type message struct {
	// The chat: its id, its name (the contact's as saved on the phone, the
	// group's, or "+<number>"), and for a person, their number.
	Chat  string `json:"chat"`
	Name  string `json:"name"`
	Phone string `json:"phone,omitempty"`
	Group bool   `json:"group,omitempty"`

	ID     string `json:"id"`
	Time   int64  `json:"time"`
	FromMe bool   `json:"from_me,omitempty"`
	// Who sent it, named like the chat (for a group, the member).
	Sender string `json:"sender,omitempty"`

	// What it says: the text, a caption, or a line for a location, a
	// contact, a poll or an event.
	Text string `json:"text,omitempty"`
	// "voice", "image", "document", "video", or "" for text.
	Kind string `json:"kind,omitempty"`
	// A voice message's or a video's length.
	Seconds  int    `json:"seconds,omitempty"`
	FileName string `json:"file_name,omitempty"`
	// What it answers, if it's a reply.
	Quote string `json:"quote,omitempty"`
	// Forwarded: someone else wrote it, the sender passed it on (the user,
	// 11.11.2026: read as the sender's own words).
	Forwarded bool `json:"forwarded,omitempty"`
	// To fetch a voice message, picture or document (Download).
	Media string `json:"media,omitempty"`
}

// namer names chats and people (liveNames; a stub in tests).
type namer interface {
	chat(jid types.JID) (name, phone string)
	person(jid types.JID, pushName string) string
	number(jid types.JID) types.JID
	me(jid types.JID) bool
}

// What a media download needs (Download): kept by the app with the message.
type media struct {
	Path string `json:"p"`
	Key  []byte `json:"k,omitempty"`
	Enc  []byte `json:"e,omitempty"`
	SHA  []byte `json:"s,omitempty"`
	Type string `json:"t"`
}

type downloadable interface {
	GetDirectPath() string
	GetMediaKey() []byte
	GetFileEncSHA256() []byte
	GetFileSHA256() []byte
}

func encodeMedia(d downloadable, t whatsmeow.MediaType) string {
	if d.GetDirectPath() == "" {
		return ""
	}
	b, _ := json.Marshal(media{d.GetDirectPath(), d.GetMediaKey(), d.GetFileEncSHA256(), d.GetFileSHA256(), string(t)})
	return base64.RawURLEncoding.EncodeToString(b)
}

func decodeMedia(s string) (media, error) {
	var m media
	b, err := base64.RawURLEncoding.DecodeString(s)
	if err == nil {
		err = json.Unmarshal(b, &m)
	}
	if err == nil && !strings.HasPrefix(m.Path, "/") {
		err = errors.New("no path")
	}
	return m, err
}

// Chats the app has nothing to do with: statuses, channels, bots.
func skipChat(jid types.JID) bool {
	switch jid.Server {
	case types.DefaultUserServer, types.HiddenUserServer, types.GroupServer, types.HostedServer, types.HostedLIDServer:
		return jid == types.PSAJID || jid == types.MetaAIJID
	}
	return true
}

// convert makes a message event into a message, or false if there's nothing
// in it to keep (a reaction, an edit, a receipt…).
func convert(evt *events.Message, n namer) (message, bool) {
	info := evt.Info
	// Edits and deletions: the message stays as it first came.
	if evt.IsEdit || info.Edit != "" {
		return message{}, false
	}
	chat := info.Chat.ToNonAD()
	// Sent to a broadcast list: it shows in the chat with whoever sent it.
	if chat.Server == types.BroadcastServer {
		if chat == types.StatusBroadcastJID || info.IsFromMe {
			return message{}, false
		}
		chat = info.Sender.ToNonAD()
	}
	if skipChat(chat) || n.me(chat) {
		return message{}, false
	}
	// A chat by its hidden id (LID): by the number, when it's known.
	if chat.Server == types.HiddenUserServer {
		if alt := info.SenderAlt; !info.IsFromMe && alt.Server == types.DefaultUserServer {
			chat = alt.ToNonAD()
		} else if alt := info.RecipientAlt; info.IsFromMe && alt.Server == types.DefaultUserServer {
			chat = alt.ToNonAD()
		} else {
			chat = n.number(chat)
		}
	}
	m := message{
		Chat:   chat.String(),
		Group:  chat.Server == types.GroupServer,
		ID:     info.ID,
		Time:   info.Timestamp.UnixMilli(),
		FromMe: info.IsFromMe,
	}
	if !content(evt.Message, &m, evt.IsViewOnce) {
		return message{}, false
	}
	m.Forwarded = contextOf(evt.Message).GetIsForwarded()
	m.Name, m.Phone = n.chat(chat)
	if m.Name == "" {
		return message{}, false
	}
	if !m.FromMe {
		if m.Group {
			m.Sender = n.person(info.Sender.ToNonAD(), info.PushName)
		} else {
			m.Sender = m.Name
		}
	}
	return m, true
}

// content fills in what the message says; false if it says nothing the
// app keeps.
func content(msg *waE2E.Message, m *message, viewOnce bool) bool {
	if msg == nil {
		return false
	}
	switch {
	case msg.GetConversation() != "":
		m.Text = msg.GetConversation()
	case msg.GetExtendedTextMessage() != nil:
		t := msg.GetExtendedTextMessage()
		m.Text = t.GetText()
		m.Quote = quote(t.GetContextInfo())
	case msg.GetAudioMessage() != nil:
		a := msg.GetAudioMessage()
		m.Kind = "voice"
		m.Seconds = int(a.GetSeconds())
		m.Media = encodeMedia(a, whatsmeow.MediaAudio)
	case msg.GetImageMessage() != nil:
		i := msg.GetImageMessage()
		m.Kind = "image"
		m.Text = i.GetCaption()
		// View once: not given to linked devices.
		if !viewOnce {
			m.Media = encodeMedia(i, whatsmeow.MediaImage)
		}
	case msg.GetDocumentMessage() != nil:
		d := msg.GetDocumentMessage()
		m.Kind = "document"
		m.FileName = firstOf(d.GetFileName(), d.GetTitle())
		m.Text = d.GetCaption()
		m.Media = encodeMedia(d, whatsmeow.MediaDocument)
	case msg.GetVideoMessage() != nil:
		v := msg.GetVideoMessage()
		m.Kind = "video"
		m.Text = v.GetCaption()
		m.Seconds = int(v.GetSeconds())
		// The app watches only short ones (and decides which).
		if !viewOnce {
			m.Media = encodeMedia(v, whatsmeow.MediaVideo)
		}
	case msg.GetLocationMessage() != nil:
		l := msg.GetLocationMessage()
		m.Text = "📍 " + firstOf(strings.TrimSpace(l.GetName()+" "+l.GetAddress()), "מיקום")
	case msg.GetLiveLocationMessage() != nil:
		m.Text = "📍 מיקום בזמן אמת"
	case msg.GetContactMessage() != nil:
		m.Text = "👤 איש קשר: " + msg.GetContactMessage().GetDisplayName()
	case msg.GetContactsArrayMessage() != nil:
		var names []string
		for _, c := range msg.GetContactsArrayMessage().GetContacts() {
			names = append(names, c.GetDisplayName())
		}
		m.Text = "👤 אנשי קשר: " + strings.Join(names, ", ")
	case poll(msg) != nil:
		p := poll(msg)
		var options []string
		for _, o := range p.GetOptions() {
			options = append(options, o.GetOptionName())
		}
		m.Text = "📊 סקר: " + p.GetName() + " (" + strings.Join(options, " / ") + ")"
	case msg.GetEventMessage() != nil:
		e := msg.GetEventMessage()
		parts := []string{"📅 אירוע: " + e.GetName()}
		if s := e.GetStartTime(); s > 0 {
			parts = append(parts, time.Unix(s, 0).Format("2006-01-02 15:04"))
		}
		if l := e.GetLocation().GetName(); l != "" {
			parts = append(parts, l)
		}
		if d := e.GetDescription(); d != "" {
			parts = append(parts, d)
		}
		m.Text = strings.Join(parts, ", ")
	default:
		return false
	}
	m.Text = strings.TrimSpace(m.Text)
	return m.Text != "" || m.Kind != ""
}

func poll(msg *waE2E.Message) *waE2E.PollCreationMessage {
	for _, p := range []*waE2E.PollCreationMessage{msg.GetPollCreationMessage(), msg.GetPollCreationMessageV2(), msg.GetPollCreationMessageV3()} {
		if p != nil {
			return p
		}
	}
	return nil
}

// contextOf is what's said about the message beside its content (whether
// it was forwarded, what it answers), for each kind that has it; nil if none.
func contextOf(msg *waE2E.Message) *waE2E.ContextInfo {
	switch {
	case msg == nil:
		return nil
	case msg.GetExtendedTextMessage() != nil:
		return msg.GetExtendedTextMessage().GetContextInfo()
	case msg.GetImageMessage() != nil:
		return msg.GetImageMessage().GetContextInfo()
	case msg.GetVideoMessage() != nil:
		return msg.GetVideoMessage().GetContextInfo()
	case msg.GetAudioMessage() != nil:
		return msg.GetAudioMessage().GetContextInfo()
	case msg.GetDocumentMessage() != nil:
		return msg.GetDocumentMessage().GetContextInfo()
	case msg.GetLocationMessage() != nil:
		return msg.GetLocationMessage().GetContextInfo()
	case msg.GetContactMessage() != nil:
		return msg.GetContactMessage().GetContextInfo()
	case msg.GetContactsArrayMessage() != nil:
		return msg.GetContactsArrayMessage().GetContextInfo()
	case msg.GetEventMessage() != nil:
		return msg.GetEventMessage().GetContextInfo()
	}
	return nil
}

// quote is the start of the message a reply answers.
func quote(ci *waE2E.ContextInfo) string {
	q := ci.GetQuotedMessage()
	if q == nil {
		return ""
	}
	var m message
	if !content(q, &m, false) {
		return ""
	}
	s := m.Text
	switch {
	case s != "":
	case m.Kind == "voice":
		s = "הודעה קולית"
	case m.Kind == "image":
		s = "תמונה"
	case m.Kind == "document":
		s = m.FileName
	}
	if r := []rune(s); len(r) > 80 {
		s = string(r[:80]) + "…"
	}
	return strings.ReplaceAll(s, "\n", " ")
}

func firstOf(s ...string) string {
	for _, x := range s {
		if x != "" {
			return x
		}
	}
	return ""
}
