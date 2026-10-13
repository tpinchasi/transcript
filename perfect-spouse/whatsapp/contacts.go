package wa

import (
	"context"
	"encoding/json"
	"errors"
	"sort"
	"time"

	"go.mau.fi/whatsmeow/types"
)

// A person or group to follow, from the linked WhatsApp (Contacts).
type contact struct {
	Chat  string `json:"chat"`
	Name  string `json:"name"`
	Phone string `json:"phone,omitempty"`
	Group bool   `json:"group,omitempty"`
	// The chat's newest message known (ms), 0 if none: the most recent first.
	Time int64 `json:"time,omitempty"`
	// Its history can be asked for (FetchHistory): a message of it is known.
	History bool `json:"history,omitempty"`
}

// Contacts lists the linked WhatsApp's people — the contacts saved on the
// phone that have WhatsApp — and its groups, as JSON (contact), the most
// recently active first. Groups are asked of WhatsApp (connected); if it
// can't answer, only those already seen are listed.
func Contacts() (string, error) {
	c, err := client()
	if err != nil {
		return "", err
	}
	if c.Store.ID == nil {
		return "", errors.New("not linked")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	all, err := c.Store.Contacts.GetAllContacts(ctx)
	if err != nil {
		return "", err
	}
	n := liveNames{}
	seen := map[string]bool{}
	var out []contact
	for jid, info := range all {
		// Saved on the phone (a name in its contacts): not everyone ever seen.
		if info.FullName == "" {
			continue
		}
		pn := n.number(jid)
		if pn.Server != types.DefaultUserServer || n.me(pn) || seen[pn.String()] {
			continue
		}
		seen[pn.String()] = true
		out = append(out, contact{Chat: pn.String(), Name: info.FullName, Phone: pn.User})
	}
	if joined, err := c.GetJoinedGroups(ctx); err == nil {
		mu.Lock()
		for _, g := range joined {
			groups[g.JID] = g.Name
		}
		mu.Unlock()
	} else {
		c.Log.Warnf("contacts: couldn't list the groups: %v", err)
	}
	mu.Lock()
	for jid, name := range groups {
		if name != "" {
			out = append(out, contact{Chat: jid.String(), Name: name, Group: true})
		}
	}
	mu.Unlock()
	anchorsMu.Lock()
	for i := range out {
		if a, ok := anchors[out[i].Chat]; ok {
			out[i].Time, out[i].History = a.Time*1000, true
		}
	}
	anchorsMu.Unlock()
	sort.SliceStable(out, func(i, j int) bool {
		if out[i].Time != out[j].Time {
			return out[i].Time > out[j].Time
		}
		return out[i].Name < out[j].Name
	})
	b, err := json.Marshal(out)
	return string(b), err
}

// HasHistory tells whether `chat`'s history can be asked for (FetchHistory).
func HasHistory(chat string) bool {
	anchorsMu.Lock()
	defer anchorsMu.Unlock()
	_, ok := anchors[chat]
	return ok
}
