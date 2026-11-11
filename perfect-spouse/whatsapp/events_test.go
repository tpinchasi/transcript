package wa

import (
	"testing"
	"time"

	"go.mau.fi/whatsmeow/proto/waE2E"
	"go.mau.fi/whatsmeow/types"
	"go.mau.fi/whatsmeow/types/events"
	"google.golang.org/protobuf/proto"
)

// Names as the phone has them: Dana is saved (also by her hidden id), the
// group is known, the stranger isn't.
type stubNames struct{}

var (
	dana     = types.NewJID("972501234567", types.DefaultUserServer)
	danaLID  = types.NewJID("123456789", types.HiddenUserServer)
	stranger = types.NewJID("972529999999", types.DefaultUserServer)
	family   = types.NewJID("120363000000000001", types.GroupServer)
	me       = types.NewJID("972541111111", types.DefaultUserServer)
)

func (stubNames) number(j types.JID) types.JID {
	if j == danaLID {
		return dana
	}
	return j
}

func (s stubNames) chat(j types.JID) (string, string) {
	switch s.number(j) {
	case dana:
		return "דנה", dana.User
	case family:
		return "משפחה", ""
	}
	return "+" + j.User, j.User
}

func (s stubNames) person(j types.JID, push string) string {
	if s.number(j) == dana {
		return "דנה"
	}
	if push != "" {
		return push
	}
	return "+" + j.User
}

func (stubNames) me(j types.JID) bool { return j.User == me.User }

var when = time.Date(2026, 10, 13, 9, 30, 0, 0, time.UTC)

func incoming(chat, sender types.JID, msg *waE2E.Message) *events.Message {
	return &events.Message{
		Info: types.MessageInfo{
			MessageSource: types.MessageSource{Chat: chat, Sender: sender, IsGroup: chat.Server == types.GroupServer},
			ID:            "ID1",
			Timestamp:     when,
			PushName:      "Dana C",
		},
		Message: msg,
	}
}

func TestText(t *testing.T) {
	m, ok := convert(incoming(dana, dana, &waE2E.Message{Conversation: proto.String("תקנה חלב בדרך")}), stubNames{})
	if !ok || m.Name != "דנה" || m.Phone != dana.User || m.Sender != "דנה" || m.Text != "תקנה חלב בדרך" || m.Kind != "" || m.Group {
		t.Fatalf("got %+v", m)
	}
	if m.Time != when.UnixMilli() {
		t.Fatalf("time %d", m.Time)
	}
}

func TestMine(t *testing.T) {
	e := incoming(dana, me, &waE2E.Message{Conversation: proto.String("בסדר")})
	e.Info.IsFromMe = true
	m, ok := convert(e, stubNames{})
	if !ok || m.Name != "דנה" || !m.FromMe || m.Sender != "" {
		t.Fatalf("got %+v", m)
	}
}

func TestHiddenID(t *testing.T) {
	// A chat by Dana's hidden id is Dana's, by her number.
	m, ok := convert(incoming(danaLID, danaLID, &waE2E.Message{Conversation: proto.String("היי")}), stubNames{})
	if !ok || m.Chat != dana.String() || m.Name != "דנה" {
		t.Fatalf("got %+v", m)
	}
}

func TestGroup(t *testing.T) {
	m, ok := convert(incoming(family, stranger, &waE2E.Message{Conversation: proto.String("מי מביא עוגה?")}), stubNames{})
	if !ok || m.Name != "משפחה" || !m.Group || m.Sender != "Dana C" || m.Phone != "" {
		t.Fatalf("got %+v", m)
	}
}

func TestReply(t *testing.T) {
	msg := &waE2E.Message{ExtendedTextMessage: &waE2E.ExtendedTextMessage{
		Text:        proto.String("כן"),
		ContextInfo: &waE2E.ContextInfo{QuotedMessage: &waE2E.Message{Conversation: proto.String("תאסוף את הילדים ב-4?")}},
	}}
	m, ok := convert(incoming(dana, dana, msg), stubNames{})
	if !ok || m.Text != "כן" || m.Quote != "תאסוף את הילדים ב-4?" {
		t.Fatalf("got %+v", m)
	}
}

func TestVoice(t *testing.T) {
	msg := &waE2E.Message{AudioMessage: &waE2E.AudioMessage{
		Seconds: proto.Uint32(12), PTT: proto.Bool(true),
		DirectPath: proto.String("/v/t62.7117-24/abc"), MediaKey: []byte{1, 2, 3},
		FileEncSHA256: []byte{4, 5}, FileSHA256: []byte{6, 7},
	}}
	m, ok := convert(incoming(dana, dana, msg), stubNames{})
	if !ok || m.Kind != "voice" || m.Seconds != 12 || m.Media == "" {
		t.Fatalf("got %+v", m)
	}
	d, err := decodeMedia(m.Media)
	if err != nil || d.Path != "/v/t62.7117-24/abc" || string(d.Key) != "\x01\x02\x03" || d.Type != "WhatsApp Audio Keys" {
		t.Fatalf("media %+v %v", d, err)
	}
}

func TestDocumentAndPicture(t *testing.T) {
	doc := &waE2E.Message{DocumentMessage: &waE2E.DocumentMessage{FileName: proto.String("הזמנה.pdf"), DirectPath: proto.String("/d")}}
	m, ok := convert(incoming(dana, dana, doc), stubNames{})
	if !ok || m.Kind != "document" || m.FileName != "הזמנה.pdf" || m.Media == "" {
		t.Fatalf("got %+v", m)
	}
	pic := &waE2E.Message{ImageMessage: &waE2E.ImageMessage{Caption: proto.String("הצעיף שראיתי"), DirectPath: proto.String("/i")}}
	m, ok = convert(incoming(dana, dana, pic), stubNames{})
	if !ok || m.Kind != "image" || m.Text != "הצעיף שראיתי" || m.Media == "" {
		t.Fatalf("got %+v", m)
	}
	e := incoming(dana, dana, pic)
	e.IsViewOnce = true
	if m, _ = convert(e, stubNames{}); m.Media != "" {
		t.Fatalf("view once has no media to fetch: %+v", m)
	}
}

func TestVideo(t *testing.T) {
	msg := &waE2E.Message{VideoMessage: &waE2E.VideoMessage{
		Caption: proto.String("ככה נראית ההזמנה"), Seconds: proto.Uint32(8),
		DirectPath: proto.String("/v/video"), MediaKey: []byte{9},
	}}
	m, ok := convert(incoming(dana, dana, msg), stubNames{})
	if !ok || m.Kind != "video" || m.Seconds != 8 || m.Text != "ככה נראית ההזמנה" || m.Media == "" {
		t.Fatalf("got %+v", m)
	}
	if d, err := decodeMedia(m.Media); err != nil || d.Type != "WhatsApp Video Keys" {
		t.Fatalf("media %+v %v", d, err)
	}
}

func TestSkipped(t *testing.T) {
	reaction := &waE2E.Message{ReactionMessage: &waE2E.ReactionMessage{Text: proto.String("👍")}}
	if _, ok := convert(incoming(dana, dana, reaction), stubNames{}); ok {
		t.Fatal("a reaction isn't a message")
	}
	status := incoming(types.StatusBroadcastJID, dana, &waE2E.Message{Conversation: proto.String("סטטוס")})
	if _, ok := convert(status, stubNames{}); ok {
		t.Fatal("statuses aren't kept")
	}
	edit := incoming(dana, dana, &waE2E.Message{Conversation: proto.String("תיקון")})
	edit.Info.Edit = types.EditAttributeMessageEdit
	if _, ok := convert(edit, stubNames{}); ok {
		t.Fatal("edits aren't kept")
	}
	self := incoming(me, me, &waE2E.Message{Conversation: proto.String("פתק לעצמי")})
	if _, ok := convert(self, stubNames{}); ok {
		t.Fatal("notes to self aren't kept")
	}
}

func TestPollAndEvent(t *testing.T) {
	p := &waE2E.Message{PollCreationMessageV3: &waE2E.PollCreationMessage{
		Name:    proto.String("מתי נפגשים?"),
		Options: []*waE2E.PollCreationMessage_Option{{OptionName: proto.String("שישי")}, {OptionName: proto.String("שבת")}},
	}}
	m, ok := convert(incoming(family, stranger, p), stubNames{})
	if !ok || m.Text != "📊 סקר: מתי נפגשים? (שישי / שבת)" {
		t.Fatalf("got %+v", m)
	}
	ev := &waE2E.Message{EventMessage: &waE2E.EventMessage{Name: proto.String("יום הולדת לסבתא"), StartTime: proto.Int64(when.Unix())}}
	m, ok = convert(incoming(family, stranger, ev), stubNames{})
	if !ok || m.Text[:len("📅 אירוע: יום הולדת לסבתא")] != "📅 אירוע: יום הולדת לסבתא" {
		t.Fatalf("got %+v", m)
	}
}

func TestBadMedia(t *testing.T) {
	if _, err := decodeMedia("not base64!"); err == nil {
		t.Fatal("expected an error")
	}
}

// Forwarded: marked, so the app doesn't read it as the sender's own words.
func TestForwarded(t *testing.T) {
	fwd := &waE2E.Message{ExtendedTextMessage: &waE2E.ExtendedTextMessage{
		Text:        proto.String("מחר יום קצר, לאסוף ב-12"),
		ContextInfo: &waE2E.ContextInfo{IsForwarded: proto.Bool(true), ForwardingScore: proto.Uint32(1)},
	}}
	m, ok := convert(incoming(dana, dana, fwd), stubNames{})
	if !ok || !m.Forwarded || m.Text != "מחר יום קצר, לאסוף ב-12" {
		t.Fatalf("got %+v", m)
	}
	pic := &waE2E.Message{ImageMessage: &waE2E.ImageMessage{Caption: proto.String("הזמנה"), ContextInfo: &waE2E.ContextInfo{IsForwarded: proto.Bool(true)}}}
	if m, _ := convert(incoming(dana, dana, pic), stubNames{}); !m.Forwarded {
		t.Fatalf("picture: got %+v", m)
	}
	plain := &waE2E.Message{Conversation: proto.String("בסדר")}
	if m, _ := convert(incoming(dana, dana, plain), stubNames{}); m.Forwarded {
		t.Fatalf("plain: got %+v", m)
	}
}
