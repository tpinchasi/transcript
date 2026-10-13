package wa

import "testing"

// A chat's newest message is kept by its key, to ask for history from; an
// older one (history coming in after a newer message) doesn't replace it.
func TestAnchorKeepsNewest(t *testing.T) {
	forgetAnchors()
	noteAnchor("972501234567@s.whatsapp.net", anchor{Chat: "123@lid", ID: "B", Time: 200})
	noteAnchor("972501234567@s.whatsapp.net", anchor{Chat: "123@lid", ID: "A", Time: 100})
	if a := anchors["972501234567@s.whatsapp.net"]; a.ID != "B" || a.Chat != "123@lid" {
		t.Fatalf("got %+v", a)
	}
	noteAnchor("972501234567@s.whatsapp.net", anchor{ID: "C", Time: 300})
	if anchors["972501234567@s.whatsapp.net"].ID != "C" {
		t.Fatal("a newer message should replace it")
	}
	if err := FetchHistory("unknown@s.whatsapp.net", 0); err == nil {
		t.Fatal("not open: expected an error")
	}
}

func TestHasHistory(t *testing.T) {
	forgetAnchors()
	noteAnchor("120363000000000001@g.us", anchor{ID: "G", Time: 10})
	if !HasHistory("120363000000000001@g.us") || HasHistory("972501234567@s.whatsapp.net") {
		t.Fatal("history is known only for chats with a known message")
	}
	if _, err := Contacts(); err == nil {
		t.Fatal("not open: expected an error")
	}
}
