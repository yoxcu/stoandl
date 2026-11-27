package main

import (
	"testing"
)

// The anchor and the speech card are re-sent under one id; with Sync Notification Dismissals (PebbleOS
// 4.46+) the watch drops an id re-sent after a dismiss, so a dismissed one must come back under a new id,
// across restarts too.
func TestDismissedCardMovesToANewID(t *testing.T) {
	a, out := newTestAssistant(t, newFakeAPI(t), nil)
	anchorIDs := func() []string {
		var ids []string
		for _, l := range out.lines() {
			if isNotify(l) && params(l)["extToken"] == anchorToken {
				ids = append(ids, params(l)["itemId"].(string))
			}
		}
		return ids
	}

	a.sendAnchor()
	a.sendAnchor()
	ids := anchorIDs()
	if len(ids) != 2 || ids[0] != uuid5(replaceIDNamespace, anchorItem) || ids[1] != ids[0] {
		t.Fatalf("an undismissed anchor keeps its id: %v", ids)
	}

	a.onDismiss(uuid5(replaceIDNamespace, "assistant:1:1:1")) // someone else's card
	a.sendAnchor()
	if ids = anchorIDs(); ids[2] != ids[0] {
		t.Fatalf("another card's dismiss moved the anchor: %v", ids)
	}

	a.onDismiss(ids[0])
	a.sendAnchor()
	ids = anchorIDs()
	if ids[3] == ids[0] || ids[3] != uuid5(replaceIDNamespace, anchorItem+":1") {
		t.Fatalf("a dismissed anchor comes back under a new id: %v", ids)
	}
	a.onDismiss(ids[0]) // the old id again: nothing to move
	if got := a.state.cardID(anchorItem); got != anchorItem+":1" {
		t.Fatalf("a stale dismiss moved the anchor to %s", got)
	}

	if got := loadState(a.statePath).cardID(anchorItem); got != anchorItem+":1" {
		t.Fatalf("the new id is in state.json: %s", got)
	}
	if got := a.state.cardID(speechCardID); got != speechCardID {
		t.Fatalf("the speech card keeps its id until it is dismissed: %s", got)
	}
	a.onDismiss(uuid5(replaceIDNamespace, speechCardID))
	if got := a.state.cardID(speechCardID); got != speechCardID+":1" {
		t.Fatalf("a dismissed speech card moves: %s", got)
	}
}
