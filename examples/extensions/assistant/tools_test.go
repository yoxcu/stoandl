package main

import (
	"context"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"
)

// toolUseBlock is one tool_use block of a streamed response, its input sent as one JSON delta.
func toolUseBlock(id, name string, input any) []string {
	js, _ := json.Marshal(input)
	partial, _ := json.Marshal(string(js))
	return []string{
		`{"type":"content_block_start","index":IDX,"content_block":{"type":"tool_use","id":"` + id + `","name":"` + name + `","input":{}}}`,
		`{"type":"content_block_delta","index":IDX,"delta":{"type":"input_json_delta","partial_json":` + string(partial) + `}}`,
	}
}

func toolResponse(id, name string, input any) fakeResponse {
	return fakeResponse{events: sseMessage("tool_use", 300, 40, toolUseBlock(id, name, input))}
}

// The plugins a test daemon lists: the weather source and the music actions.
var testCatalog = []any{
	map[string]any{"uuid": "w-uuid", "kind": "builtin", "name": "Weather", "description": "Forecast",
		"sources": []any{map[string]any{"category": "weather", "item": "location", "properties": []any{"temperature"}, "multiple": true}},
		"actions": []any{}},
	map[string]any{"uuid": "m-uuid", "kind": "builtin", "name": "Music", "description": "What is playing",
		"sources": []any{map[string]any{"category": "music", "item": "track"}},
		"actions": []any{map[string]any{"name": "set_playing", "description": "Resume or pause playback.",
			"parameters": map[string]any{"type": "object", "properties": map[string]any{"on": map[string]any{"type": "boolean"}}}}}},
}

// A weather envelope with a place offset of +02:00 and an hourly series from 12:00 UTC.
var testEnvelope = map[string]any{"pluginUuid": "w-uuid", "instances": []any{map[string]any{
	"instanceId": "berlin",
	"properties": map[string]any{
		"name":        map[string]any{"shortText": map[string]any{"text": "Berlin"}},
		"temperature": map[string]any{"numericValue": map[string]any{"value": 14, "unit": "°C"}, "shortText": map[string]any{"text": "14°"}},
		"utc_offset":  map[string]any{"numericValue": map[string]any{"value": 120}},
		"condition":   map[string]any{"icon": map[string]any{"pixels": "AAAA", "palette": "", "width": 1, "height": 1}},
		"hourly_temperature": map[string]any{"series": map[string]any{"start": time.Date(2026, 10, 22, 12, 0, 0, 0, time.UTC).Unix(),
			"stepSec": 3600, "numericValue": map[string]any{"values": []any{14, 15.5}, "unit": "°C"}}},
	},
}}}

func withCatalogWait(t *testing.T) {
	old := catalogWait
	t.Cleanup(func() { catalogWait = old })
	catalogWait = 2 * time.Second
}

func setNow(a *assistant, now time.Time) {
	a.mu.Lock()
	a.now = func() time.Time { return now }
	a.mu.Unlock()
}

func storedTurn(t *testing.T, a *assistant, n map[string]any) Turn {
	t.Helper()
	a.mu.Lock()
	defer a.mu.Unlock()
	conv, _, _ := parseToken(n["extToken"].(string))
	turn := a.hist.find(conv).Turns[0]
	if turn.Err != 0 || len(turn.Content) != 1 || strings.Contains(string(turn.Content[0]), "tool_") {
		t.Fatalf("stored turn: %+v", turn)
	}
	return turn
}

func requestsOf(out *syncBuf, method string) []map[string]any {
	var got []map[string]any
	for _, l := range out.lines() {
		if l["method"] == method {
			got = append(got, params(l))
		}
	}
	return got
}

func TestRenderForModel(t *testing.T) {
	raw, _ := json.Marshal(testEnvelope)
	got, err := renderForModel(raw, "", time.UTC)
	if err != nil {
		t.Fatal(err)
	}
	want := `{"instances":[{"id":"berlin","hourly_temperature":{"Thursday 2026-10-22 14:00":"14°C","Thursday 2026-10-22 15:00":"15.5°C"},` +
		`"name":"Berlin","temperature":"14°C","utc_offset":"120"}]}`
	if got != want {
		t.Fatalf("rendered\n%s\nwant\n%s", got, want)
	}
	if got, _ := renderForModel(raw, "paris", time.UTC); got != `{"instances":null}` {
		t.Fatalf("an instance filter keeps only that instance: %s", got)
	}
	if s := formatNumber(3, "km"); s != "3 km" {
		t.Fatal(s)
	}
}

// Which tools a question carries follows the settings; the reply tool only for a question from the app, and
// only while the daemon says the notification on screen when the app opened takes a reply.
func TestToolsFollowTheSettings(t *testing.T) {
	withCatalogWait(t)
	old := hostWait
	t.Cleanup(func() { hostWait = old })
	hostWait = 50 * time.Millisecond
	f := newFakeAPI(t)
	a, out := newTestAssistant(t, f, map[string]string{"tools.watch_actions": "true", "tools.reply": "true", "notes_dir": t.TempDir()})
	opened := time.Date(2026, 11, 27, 10, 14, 5, 0, time.UTC)
	a.mu.Lock()
	a.appOpenedAt = opened
	a.mu.Unlock()
	var mu sync.Mutex
	canReply := map[string]any{"replyable": true}
	stop := fakeHost(a, out, func(l map[string]any) map[string]any {
		switch l["method"] {
		case "listPlugins":
			return map[string]any{"plugins": testCatalog}
		case "canReplyToDisplayed":
			mu.Lock()
			defer mu.Unlock()
			return canReply
		}
		return nil
	})
	defer stop()
	answer := func(res map[string]any) { mu.Lock(); canReply = res; mu.Unlock() }
	ctx := context.Background()
	names := func(ts toolSet) string {
		b, _ := json.Marshal(askRequest{Model: modelHaiku, MaxTokens: 10, Prompt: "q", Tools: ts}.params().Tools)
		var got []string
		for _, n := range []string{todoTool, readTool, actionTool, timerTool, reminderTool, noteTool, replyTool} {
			if strings.Contains(string(b), `"name":"`+n+`"`) {
				got = append(got, n)
			}
		}
		return strings.Join(got, " ")
	}
	const all = "add_todo read_watch_data run_watch_action set_timer set_reminder add_note"
	if got := names(a.tools(ctx, originApp)); got != all+" reply_to_notification" {
		t.Fatalf("app: %s", got)
	}
	if got := requestsOf(out, "canReplyToDisplayed"); len(got) != 1 || got[0]["at"] != "2026-11-27T10:14:05Z" {
		t.Fatalf("canReplyToDisplayed asks about the app's opening, as the reply does: %v", got)
	}
	if got := names(a.tools(ctx, originNotif)); got != all {
		t.Fatalf("notification: %s", got)
	}
	if n := len(requestsOf(out, "canReplyToDisplayed")); n != 1 {
		t.Fatalf("a question from a card doesn't ask the daemon, got %d requests", n)
	}
	if n := len(requestsOf(out, "listPlugins")); n != 1 {
		t.Fatalf("the plugin list is fetched once a minute, got %d requests", n)
	}
	for _, c := range []struct {
		name   string
		answer map[string]any
		offer  bool
	}{
		{"nothing replyable on screen", map[string]any{"replyable": false}, false},
		{"a daemon older than canReplyToDisplayed", map[string]any{"error": map[string]any{"message": "method not found: canReplyToDisplayed"}}, true},
		{"another error", map[string]any{"error": map[string]any{"message": "canReplyToDisplayed: libpebble3 not started"}}, false},
		{"no answer", nil, false},
	} {
		answer(c.answer)
		got := names(a.tools(ctx, originApp))
		if offered := strings.HasSuffix(got, replyTool); offered != c.offer || strings.TrimSuffix(strings.TrimSuffix(got, replyTool), " ") != all {
			t.Fatalf("%s: %s", c.name, got)
		}
	}
	a.cfg = parseConfig(map[string]string{})
	before := len(requestsOf(out, "canReplyToDisplayed"))
	if got := names(a.tools(ctx, originApp)); got != "add_todo read_watch_data set_timer set_reminder" {
		t.Fatalf("defaults: %s", got)
	}
	if n := len(requestsOf(out, "canReplyToDisplayed")); n != before {
		t.Fatalf("with tools.reply off the daemon isn't asked")
	}
	b, _ := json.Marshal(a.tools(ctx, originApp).params())
	if !strings.Contains(string(b), `category \"weather\", item \"location\"`) || !strings.Contains(string(b), "note: ...") {
		t.Fatalf("read_watch_data lists the sources, add_todo takes notes without add_note: %s", b)
	}
}

// A read goes to the daemon, its result back to Claude in a second request, and the answer is stored as text.
func TestReadWatchDataAnswersFromTheDaemon(t *testing.T) {
	withCatalogWait(t)
	f := newFakeAPI(t,
		toolResponse("toolu_1", readTool, readInput{Category: "weather", Item: "location"}),
		textResponse("Tomorrow 15°C at 15:00."),
	)
	a, out := newTestAssistant(t, f, nil)
	stop := fakeHost(a, out, func(l map[string]any) map[string]any {
		switch l["method"] {
		case "listPlugins":
			return map[string]any{"plugins": testCatalog}
		case "readPlugin":
			return map[string]any{"envelope": testEnvelope}
		case "keepAwake":
			return map[string]any{"token": "t"}
		}
		return nil
	})
	defer stop()
	a.onReply("item1", anchorToken, "what's the weather tomorrow")
	n := params(waitFor(t, out, "answer card", isNotify))
	if n["body"] != "Tomorrow 15°C at 15:00." {
		t.Fatalf("body %q", n["body"])
	}
	if got := requestsOf(out, "readPlugin"); len(got) != 1 || got[0]["category"] != "weather" || got[0]["item"] != "location" {
		t.Fatalf("readPlugin: %v", got)
	}
	reqs := f.requests()
	if len(reqs) != 2 {
		t.Fatalf("a read takes two requests, sent %d", len(reqs))
	}
	if !strings.Contains(fmt.Sprint(reqs[0]["tools"]), readTool) {
		t.Fatalf("first request tools: %v", reqs[0]["tools"])
	}
	msgs := reqs[1]["messages"].([]any)
	result, _ := json.Marshal(msgs[len(msgs)-1])
	if !strings.Contains(string(result), `"tool_result"`) || !strings.Contains(string(result), "Thursday 2026-10-22 15:00") ||
		strings.Contains(string(result), "pixels") {
		t.Fatalf("tool result: %s", result)
	}
	if turn := storedTurn(t, a, n); turn.Text != "Tomorrow 15°C at 15:00." {
		t.Fatalf("stored %q", turn.Text)
	}
}

// An action runs only after Do it on the wrist; Cancel never reaches invokePlugin.
func TestActionAskedOnTheWrist(t *testing.T) {
	in := actionInput{Plugin: "m-uuid", Action: "set_playing", Args: map[string]any{"on": false},
		Question: "Pause the music?", Confirmation: "Music paused."}
	for _, c := range []struct {
		press, want string
		invoked     bool
	}{{actionYes, "Music paused.", true}, {actionNo, "Not done.", false}} {
		t.Run(c.press, func(t *testing.T) {
			withCatalogWait(t)
			f := newFakeAPI(t, toolResponse("toolu_1", actionTool, in))
			a, out := newTestAssistant(t, f, map[string]string{"tools.watch_actions": "true"})
			stop := fakeHost(a, out, func(l map[string]any) map[string]any {
				switch l["method"] {
				case "listPlugins":
					return map[string]any{"plugins": testCatalog}
				case "invokePlugin":
					return map[string]any{"ok": true, "text": "Paused"}
				case "keepAwake":
					return map[string]any{"token": "t"}
				}
				return nil
			})
			defer stop()
			a.onReply("item1", anchorToken, "pause the music")
			card := params(waitFor(t, out, "confirmation card", func(l map[string]any) bool {
				return isNotify(l) && strings.HasPrefix(fmt.Sprint(params(l)["extToken"]), confirmPrefix)
			}))
			if card["title"] != "Pause the music?" || !strings.Contains(fmt.Sprint(card["actions"]), "Do it") {
				t.Fatalf("card: %v", card)
			}
			if len(requestsOf(out, "invokePlugin")) != 0 {
				t.Fatal("invoked before the press")
			}
			a.onAction("item9", card["extToken"].(string), c.press)
			n := params(waitFor(t, out, "answer card", func(l map[string]any) bool {
				return isNotify(l) && params(l)["extToken"] != card["extToken"]
			}))
			if n["body"] != c.want {
				t.Fatalf("body %q, want %q", n["body"], c.want)
			}
			got := requestsOf(out, "invokePlugin")
			if !c.invoked {
				if len(got) != 0 {
					t.Fatalf("a declined action was invoked: %v", got)
				}
			} else if len(got) != 1 || got[0]["plugin"] != "m-uuid" || got[0]["action"] != "set_playing" ||
				fmt.Sprint(got[0]["args"]) != "map[on:false]" {
				t.Fatalf("invokePlugin: %v", got)
			}
			waitFor(t, out, "card closed", func(l map[string]any) bool {
				return l["method"] == "closeNotification" && params(l)["itemId"] == uuid5(replaceIDNamespace, "assistant:confirm:1")
			})
			if len(f.requests()) != 1 {
				t.Fatalf("an action takes one request, sent %d", len(f.requests()))
			}
			storedTurn(t, a, n)
		})
	}
}

// An action the daemon doesn't answer in time, or answers TIMEOUT, may still happen: the answer says so.
func TestActionTimeoutMayStillHappen(t *testing.T) {
	defer func(d time.Duration) { invokeWait = d }(invokeWait)
	invokeWait = 100 * time.Millisecond
	in := actionInput{Plugin: "m-uuid", Action: "set_playing", Args: map[string]any{"on": false},
		Question: "Pause the music?", Confirmation: "Music paused."}
	for name, answer := range map[string]map[string]any{
		"no answer": nil,
		"TIMEOUT":   {"ok": false, "code": "TIMEOUT", "message": "no response in 20s"},
	} {
		t.Run(name, func(t *testing.T) {
			withCatalogWait(t)
			f := newFakeAPI(t, toolResponse("toolu_1", actionTool, in))
			a, out := newTestAssistant(t, f, map[string]string{"tools.watch_actions": "true"})
			stop := fakeHost(a, out, func(l map[string]any) map[string]any {
				switch l["method"] {
				case "listPlugins":
					return map[string]any{"plugins": testCatalog}
				case "invokePlugin":
					return answer
				case "keepAwake":
					return map[string]any{"token": "t"}
				}
				return nil
			})
			defer stop()
			a.onReply("item1", anchorToken, "pause the music")
			card := params(waitFor(t, out, "confirmation card", func(l map[string]any) bool {
				return isNotify(l) && strings.HasPrefix(fmt.Sprint(params(l)["extToken"]), confirmPrefix)
			}))
			a.onAction("item9", card["extToken"].(string), actionYes)
			n := params(waitFor(t, out, "answer card", func(l map[string]any) bool {
				return isNotify(l) && params(l)["extToken"] != card["extToken"]
			}))
			if n["body"] != "No answer yet: it may still happen." {
				t.Fatalf("body %q", n["body"])
			}
		})
	}
}

// A timer and a reminder become one addReminder each, the moment sent with its offset, the answer saying it.
func TestTimerAndReminder(t *testing.T) {
	now := time.Date(2026, 10, 21, 23, 2, 0, 0, berlin(t))
	cases := []struct {
		name, tool string
		input      any
		want, at   string
	}{
		{"timer", timerTool, timerInput{Minutes: 10, Label: "Tea", Confirmation: "Timer set for 10 minutes, until {due}."},
			"Timer set for 10 minutes, until 23:12.", "2026-10-21T23:12:00+02:00"},
		{"reminder", reminderTool, reminderInput{Title: "Call Alice", At: "2026-10-22T17:00", Confirmation: "I'll remind you to call Alice {due}."},
			"I'll remind you to call Alice tomorrow, Thursday 22 October, 17:00.", "2026-10-22T17:00:00+02:00"},
		{"past reminder", reminderTool, reminderInput{Title: "Call Alice", At: "2026-10-21T17:00", Confirmation: "{due}"},
			"Couldn't set the reminder: that time has passed", ""},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			f := newFakeAPI(t, toolResponse("toolu_1", c.tool, c.input))
			a, out := newTestAssistant(t, f, map[string]string{"language": "English"})
			setNow(a, now)
			stop := fakeHost(a, out, func(l map[string]any) map[string]any {
				switch l["method"] {
				case "addReminder":
					return map[string]any{"itemId": "pin-1"}
				case "keepAwake":
					return map[string]any{"token": "t"}
				}
				return nil
			})
			defer stop()
			a.onReply("item1", anchorToken, "remind me")
			n := params(waitFor(t, out, "answer card", isNotify))
			if n["body"] != c.want {
				t.Fatalf("body %q, want %q", n["body"], c.want)
			}
			got := requestsOf(out, "addReminder")
			if c.at == "" {
				if len(got) != 0 {
					t.Fatalf("a past reminder was sent: %v", got)
				}
			} else if len(got) != 1 || got[0]["at"] != c.at {
				t.Fatalf("addReminder: %v, want at %s", got, c.at)
			}
			if len(f.requests()) != 1 {
				t.Fatalf("one request, sent %d", len(f.requests()))
			}
			storedTurn(t, a, n)
		})
	}
}

// A note is appended to the day's Markdown file in notes_dir.
func TestNoteAppended(t *testing.T) {
	dir := filepath.Join(t.TempDir(), "notes")
	f := newFakeAPI(t, toolResponse("toolu_1", noteTool, noteInput{Text: "Parking spot **C4**", Confirmation: "Noted: C4."}))
	a, out := newTestAssistant(t, f, map[string]string{"notes_dir": dir})
	setNow(a, time.Date(2026, 10, 21, 23, 2, 0, 0, berlin(t)))
	a.onReply("item1", anchorToken, "note the parking spot is C4")
	n := params(waitFor(t, out, "answer card", isNotify))
	if n["body"] != "Noted: C4." {
		t.Fatalf("body %q", n["body"])
	}
	b, err := os.ReadFile(filepath.Join(dir, "2026-10-21.md"))
	if err != nil || string(b) != "## 23:02\n\nParking spot **C4**\n\n" {
		t.Fatalf("note file %q, %v", b, err)
	}
	if st, _ := os.Stat(filepath.Join(dir, "2026-10-21.md")); st.Mode().Perm() != 0o600 {
		t.Fatalf("mode %v", st.Mode())
	}
	storedTurn(t, a, n)
}

// reply_to_notification replies to what was on screen when the app opened, and says whose it was.
func TestReplyToNotification(t *testing.T) {
	opened := time.Date(2026, 11, 27, 10, 14, 5, 0, time.UTC)
	in, _ := json.Marshal(replyInput{Text: "On my way"})
	cases := []struct {
		name   string
		origin origin
		answer map[string]any
		self   bool
		want   string
	}{
		{"sent", originApp, map[string]any{"result": "sent", "title": "Alice"}, false, "Replied to Alice: On my way"},
		{"none", originApp, map[string]any{"result": "none"}, false,
			"No notification was on the watch. Replying needs stoandl's Settings → Notifications → Tell stoandl what's on screen (PebbleOS 4.40+)."},
		{"own card", originApp, map[string]any{"result": "sent", "title": "Ask Claude"}, true,
			"The watch showed one of Claude's cards: open the notification to answer, then the Assistant app."},
		{"from a card", originNotif, nil, false, "Open the Assistant app over the notification to reply to it."},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			f := newFakeAPI(t)
			a, out := newTestAssistant(t, f, map[string]string{"tools.reply": "true"})
			a.mu.Lock()
			a.appOpenedAt = opened
			a.mu.Unlock()
			stop := fakeHost(a, out, func(l map[string]any) map[string]any {
				if l["method"] != "replyToDisplayed" {
					return nil
				}
				if c.self {
					a.onReply("anchor-item", anchorToken, "On my way") // the daemon routed it to our own card
				}
				return c.answer
			})
			defer stop()
			o := a.runTool(context.Background(), &job{origin: c.origin}, toolSet{Reply: true}, toolCall{ID: "t", Name: replyTool, Input: in})
			if o.Say != c.want {
				t.Fatalf("say %q, want %q", o.Say, c.want)
			}
			got := requestsOf(out, "replyToDisplayed")
			if c.answer == nil {
				if len(got) != 0 {
					t.Fatalf("replied from a notification card: %v", got)
				}
				return
			}
			if len(got) != 1 || got[0]["text"] != "On my way" || got[0]["at"] != "2026-11-27T10:14:05Z" {
				t.Fatalf("replyToDisplayed: %v", got)
			}
			if len(f.requests()) != 0 {
				t.Fatalf("a reply to the assistant's own card must not be asked: %d requests", len(f.requests()))
			}
		})
	}
}
