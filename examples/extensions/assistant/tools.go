package main

import (
	"context"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"time"

	"github.com/anthropics/anthropic-sdk-go"
)

// The tools besides add_todo and web_lookup, each behind a setting (config.go). All but read_watch_data
// work like add_todo: Claude writes the answer into the call, the tool runs here, and that text (with the
// outcome filled in) is the answer, one request. read_watch_data needs a second request: Claude gets the
// data as a tool_result and writes the answer from it. Either way the turn is stored as text only.
const (
	readTool     = "read_watch_data"
	actionTool   = "run_watch_action"
	timerTool    = "set_timer"
	reminderTool = "set_reminder"
	noteTool     = "add_note"
	replyTool    = "reply_to_notification"
)

// toolSet is what one request offers besides add_todo and web_lookup. The zero value offers neither.
type toolSet struct {
	Sources   []PluginInfo // plugins with sources: read_watch_data
	Actions   []PluginInfo // plugins with actions: run_watch_action
	Reminders bool         // set_timer, set_reminder
	Notes     bool         // add_note
	Reply     bool         // reply_to_notification (the app is open)
}

// toolCall is one tool_use block of Claude's.
type toolCall struct {
	ID    string
	Name  string
	Input json.RawMessage
}

// toolOutcome is what a tool did: Say is the answer text for a one-request tool, Result the tool_result for
// read_watch_data (or for any tool answered in the same round as a read).
type toolOutcome struct {
	Say     string
	Result  string
	IsError bool
}

// isDataTool: the call's result goes back to Claude instead of being the answer.
func isDataTool(name string) bool { return name == readTool }

// localToolCalls are msg's tool_use blocks other than web_lookup, in order.
func localToolCalls(msg anthropic.BetaMessage) []toolCall {
	var out []toolCall
	for _, b := range msg.Content {
		if b.Type == "tool_use" && b.Name != lookupTool {
			out = append(out, toolCall{ID: b.ID, Name: b.Name, Input: b.Input})
		}
	}
	return out
}

func tool(name, desc string, props map[string]any, required ...string) anthropic.BetaToolUnionParam {
	return anthropic.BetaToolUnionParam{OfTool: &anthropic.BetaToolParam{
		Name:        name,
		Description: anthropic.String(desc),
		InputSchema: anthropic.BetaToolInputSchemaParam{Properties: props, Required: required},
	}}
}

func strProp(desc string) map[string]any {
	return map[string]any{"type": "string", "description": desc}
}

// confirmationProp is the answer Claude writes into a one-request tool's call.
func confirmationProp(what string) map[string]any {
	return strProp("One short sentence in the user's language saying " + what)
}

// params are the tool definitions for ts, add_todo first (notes: "note: ..." goes to add_note).
func (ts toolSet) params() []anthropic.BetaToolUnionParam {
	out := []anthropic.BetaToolUnionParam{todoToolParam(ts.Notes)}
	if len(ts.Sources) > 0 {
		out = append(out, tool(readTool, "Read live data from the user's phone and watch: "+describeSources(ts.Sources)+
			" Call it, before writing any answer text, when the question is about one of these (\"what's the weather "+
			"tomorrow\", \"what's playing\", \"how full is my watch battery\"); prefer it over web_lookup. Times in "+
			"the result are local wall-clock times: quote them rather than computing your own.",
			map[string]any{
				"category": strProp("The source's category, exactly as listed"),
				"item":     strProp("The source's item, exactly as listed"),
				"instance": strProp("Only to narrow a source with several instances to one instance id"),
			}, "category", "item"))
	}
	if len(ts.Actions) > 0 {
		out = append(out, tool(actionTool, "Do something on the user's phone or watch: "+describeActions(ts.Actions)+
			" Call it, before writing any answer text, when the user asks for one of these (\"pause the music\", "+
			"\"next track\"). The user confirms on the watch first.",
			map[string]any{
				"plugin":       strProp("The plugin's uuid, exactly as listed"),
				"action":       strProp("The action's name, exactly as listed"),
				"args":         map[string]any{"type": "object", "description": "The action's arguments, per its parameters"},
				"question":     strProp("The question the watch asks before it is done, in the user's language, at most 6 words, such as \"Pause the music?\""),
				"confirmation": confirmationProp("it is done, such as \"Music paused.\""),
			}, "plugin", "action", "question", "confirmation"))
	}
	if ts.Reminders {
		out = append(out,
			tool(timerTool, "Start a timer: the watch buzzes when it is up. Call it, before writing any answer text, "+
				"when the user asks for a timer or to be reminded after a duration (\"10 minute timer\", \"remind me in "+
				"half an hour to take the cake out\").",
				map[string]any{
					"minutes": map[string]any{"type": "number", "description": "The duration in minutes, from now"},
					"label":   strProp("What it is for, short, in the user's language, such as \"Cake\"; empty if not said"),
					"confirmation": confirmationProp("the timer is set, with {due} where the end time goes, such as " +
						"\"Timer set for 10 minutes, until {due}.\""),
				}, "minutes", "confirmation"),
			tool(reminderTool, "Set a reminder at a time: the watch buzzes then. Call it, before writing any answer "+
				"text, when the user wants to be reminded at a clock time (\"remind me at 5 to call Alice\"); for a "+
				"duration from now use set_timer. Prefer it over add_todo when the user says when to be reminded.",
				map[string]any{
					"title": strProp("What to be reminded of, a short imperative in the user's language, such as \"Call Alice\""),
					"at": strProp("YYYY-MM-DDTHH:MM local wall time without an offset or Z; copy the date from the Days " +
						"line of the message. 12 AM is 00:00 at the start of that day, 12 PM is noon. If the day or AM/PM " +
						"is unclear, or the time would be in the past, ask instead of calling"),
					"note": strProp("Details beyond the title, if any"),
					"confirmation": confirmationProp("the reminder is set, without any day or time words, with {due} " +
						"where the day and time go, such as \"I'll remind you to call Alice {due}.\""),
					"lang": strProp("The language of the confirmation as a two-letter code, such as en or de"),
				}, "title", "at", "confirmation"))
	}
	if ts.Notes {
		out = append(out, tool(noteTool, "Save a note for later: a fact, idea or thought the user wants kept (\"note: "+
			"the parking spot is C4\", \"write down that ...\"). Not for something to do: that is add_todo. Call it "+
			"before writing any answer text.",
			map[string]any{
				"text":         strProp("The note as Markdown, close to the user's words; fix obvious speech recognition errors"),
				"confirmation": confirmationProp("it is noted, such as \"Noted.\""),
			}, "text", "confirmation"))
	}
	if ts.Reply {
		out = append(out, tool(replyTool, "Reply to the notification the watch showed when the user opened this app "+
			"(a message from someone). Call it, before writing any answer text, when the request starts with "+
			"\"reply\" or \"answer\" (\"reply on my way\", \"tell her yes\"), with the rest of the request as the text.",
			map[string]any{
				"text": strProp("The reply, quoted from what the user said after 'reply', in the user's language"),
			}, "text"))
	}
	return out
}

// describeSources lists the readable sources, one per category/item: "- Weather: category weather, item
// location (several instances)".
func describeSources(plugins []PluginInfo) string {
	var b strings.Builder
	seen := map[string]bool{}
	for _, p := range plugins {
		for _, s := range p.Sources {
			key := s.Category + "/" + s.Item
			if seen[key] {
				continue // the host reads the plugin the user prefers for it
			}
			seen[key] = true
			fmt.Fprintf(&b, "\n- %s: category %q, item %q", p.Name, s.Category, s.Item)
			if len(s.Properties) > 0 {
				fmt.Fprintf(&b, " (%s)", strings.Join(s.Properties, ", "))
			}
			if s.Multiple {
				b.WriteString(", several instances")
			}
		}
	}
	return b.String() + "\n"
}

// describeActions lists the actions: "- Music (uuid …): set_playing {…}: Resume or pause playback."
func describeActions(plugins []PluginInfo) string {
	var b strings.Builder
	for _, p := range plugins {
		for _, a := range p.Actions {
			fmt.Fprintf(&b, "\n- %s, plugin %q: action %q", p.Name, p.UUID, a.Name)
			if len(a.Parameters) > 0 && string(a.Parameters) != "null" {
				fmt.Fprintf(&b, ", parameters %s", a.Parameters)
			}
			if a.Description != "" {
				b.WriteString(": " + strings.TrimSuffix(a.Description, "."))
			}
		}
	}
	return b.String() + "\n"
}

// withSources keeps the plugins that serve a source; withActions those that offer an action.
func withSources(ps []PluginInfo) []PluginInfo {
	var out []PluginInfo
	for _, p := range ps {
		if len(p.Sources) > 0 {
			out = append(out, p)
		}
	}
	return out
}

func withActions(ps []PluginInfo) []PluginInfo {
	var out []PluginInfo
	for _, p := range ps {
		if len(p.Actions) > 0 {
			out = append(out, p)
		}
	}
	return out
}

// Overridable in tests.
var (
	catalogWait = 2 * time.Second  // how long a question waits for the plugin list
	catalogAge  = time.Minute      // a list older than this is fetched again
	readWait    = 20 * time.Second // the daemon's read gives up after 15 s
	confirmWait = 45 * time.Second // a confirmation not answered by then is a no
	hostWait    = 10 * time.Second // a reminder, a reply
	// The daemon gives an action 20 s (a .pbw plugin's own request limit) before it answers TIMEOUT.
	invokeWait = 25 * time.Second
)

// pluginCatalog is the host's plugin list for this question, fetched again when older than catalogAge: from
// the cache when the host doesn't answer within catalogWait (nil before the first answer, or with plugins off).
func (a *assistant) pluginCatalog() []PluginInfo {
	a.mu.Lock()
	fresh := !a.catalogAt.IsZero() && time.Since(a.catalogAt) < catalogAge
	cached := a.catalog
	a.mu.Unlock()
	if fresh {
		return cached
	}
	done := make(chan []PluginInfo, 1)
	a.ext.ListPlugins(func(ps []PluginInfo, err string) {
		if err != "" && err != "off" {
			a.ext.Logf("tools: no plugin list: %s", err)
		}
		a.mu.Lock()
		a.catalog, a.catalogAt = ps, time.Now()
		a.mu.Unlock()
		done <- ps
	})
	select {
	case ps := <-done:
		return ps
	case <-time.After(catalogWait):
		return cached
	}
}

// tools is the tool set for a question from o.
func (a *assistant) tools(ctx context.Context, o origin) toolSet {
	ts := toolSet{Reminders: a.cfg.Reminders, Notes: a.cfg.NotesDir != ""}
	ts.Reply = a.cfg.Reply && o == originApp && a.replyable(ctx)
	if a.cfg.WatchData || a.cfg.WatchActions {
		ps := a.pluginCatalog()
		if a.cfg.WatchData {
			ts.Sources = withSources(ps)
		}
		if a.cfg.WatchActions {
			ts.Actions = withActions(ps)
		}
	}
	return ts
}

// replyable says whether reply_to_notification would reach a notification: the daemon's
// canReplyToDisplayed at the same `at` the reply passes (the app's latest HELLO). A daemon older than that
// call keeps the tool offered (its replyToDisplayed still says when nothing was on screen); no answer within
// hostWait, or another error, leaves it out.
func (a *assistant) replyable(ctx context.Context) bool {
	a.mu.Lock()
	at := a.appOpenedAt
	a.mu.Unlock()
	type outcome struct {
		ok  bool
		err string
	}
	ch := make(chan outcome, 1)
	a.ext.CanReplyToDisplayed(at, func(ok bool, err string) { ch <- outcome{ok, err} })
	o, werr := waitHost(ctx, ch, hostWait)
	if werr != "" {
		o.err = werr
	}
	a.ext.Logf("reply: canReplyToDisplayed replyable=%t err=%q", o.ok, o.err)
	if o.err != "" {
		return strings.HasPrefix(o.err, "method not found")
	}
	return o.ok
}

// runTool runs one call Claude made for j. A todo goes to addTodo; an unknown tool says so.
func (a *assistant) runTool(ctx context.Context, j *job, ts toolSet, c toolCall) toolOutcome {
	switch c.Name {
	case todoTool:
		var in todoInput
		if json.Unmarshal(c.Input, &in) != nil || strings.TrimSpace(in.Title) == "" {
			return failed("Couldn't save the to-do: no title")
		}
		return said(a.addTodo(ctx, in))
	case readTool:
		return a.readData(ctx, c.Input)
	case actionTool:
		return a.runAction(ctx, ts, c.Input)
	case timerTool:
		return a.setTimer(ctx, c.Input)
	case reminderTool:
		return a.setReminder(ctx, c.Input)
	case noteTool:
		return a.addNote(c.Input)
	case replyTool:
		return a.replyToNotification(ctx, j, c.Input)
	}
	a.ext.Logf("tools: unknown tool %q", c.Name)
	return failed("Couldn't do that: unknown tool " + c.Name)
}

func said(s string) toolOutcome   { return toolOutcome{Say: s, Result: s} }
func failed(s string) toolOutcome { return toolOutcome{Say: s, Result: s, IsError: true} }

const noAnswer = "no answer from stoandl"

func waitHost[T any](ctx context.Context, ch <-chan T, d time.Duration) (T, string) {
	var zero T
	select {
	case v := <-ch:
		return v, ""
	case <-time.After(d):
		return zero, noAnswer
	case <-ctx.Done():
		return zero, "cancelled"
	}
}

// hostError words a daemon error for the watch: "off" and an old daemon get their own sentence.
func hostError(what, err, offHint string) string {
	switch {
	case err == "off" && offHint != "":
		return offHint
	case strings.HasPrefix(err, "method not found"):
		return "Couldn't " + what + ": this stoandl is too old for it."
	}
	return "Couldn't " + what + ": " + err
}

const pluginsOffHint = "Plugins are off: turn them on in stoandl, Settings → Apps & plugins → Plugins."

type readInput struct {
	Category string `json:"category"`
	Item     string `json:"item"`
	Instance string `json:"instance"`
}

// readData reads one source for Claude, its times in the host's zone.
func (a *assistant) readData(ctx context.Context, raw json.RawMessage) toolOutcome {
	var in readInput
	if json.Unmarshal(raw, &in) != nil || in.Category == "" || in.Item == "" {
		return failed("read_watch_data needs a category and an item")
	}
	type read struct {
		env json.RawMessage
		err string
	}
	ch := make(chan read, 1)
	a.ext.ReadPlugin(in.Category, in.Item, "", nil, func(env json.RawMessage, err string) { ch <- read{env, err} })
	r, werr := waitHost(ctx, ch, readWait)
	if werr != "" {
		r.err = werr
	}
	a.ext.Logf("tools: read %s/%s err=%q", in.Category, in.Item, r.err)
	if r.err != "" {
		return failed(hostError("read "+in.Category+"/"+in.Item, r.err, pluginsOffHint))
	}
	out, err := renderForModel(r.env, in.Instance, a.now().Location())
	if err != nil {
		return failed("Couldn't read " + in.Category + "/" + in.Item + ": " + err.Error())
	}
	return toolOutcome{Result: out}
}

type actionInput struct {
	Plugin       string         `json:"plugin"`
	Action       string         `json:"action"`
	Args         map[string]any `json:"args"`
	Question     string         `json:"question"`
	Confirmation string         `json:"confirmation"`
}

// runAction asks on the wrist, with Claude's question as the card's title, and only on Do it invokes the
// action. The host trusts the extension, so this confirmation is the user's only say.
func (a *assistant) runAction(ctx context.Context, ts toolSet, raw json.RawMessage) toolOutcome {
	var in actionInput
	if json.Unmarshal(raw, &in) != nil {
		return failed("Couldn't do that: unreadable request")
	}
	var plugin *PluginInfo
	var action *PluginAction
	for i := range ts.Actions {
		p := &ts.Actions[i]
		if p.UUID != in.Plugin && !strings.EqualFold(p.Name, in.Plugin) {
			continue
		}
		for k := range p.Actions {
			if p.Actions[k].Name == in.Action {
				plugin, action = p, &p.Actions[k]
			}
		}
	}
	if action == nil {
		a.ext.Logf("tools: no action %s/%s", in.Plugin, in.Action)
		return failed("Couldn't do that: no such action")
	}
	question := strings.TrimSpace(in.Question)
	if question == "" {
		question = plugin.Name + ": " + action.Name + "?"
	}
	detail := plugin.Name
	if action.Description != "" {
		detail += ": " + action.Description
	}
	if !a.confirm(ctx, question, detail) {
		a.ext.Logf("tools: action %s/%s declined", plugin.Name, action.Name)
		return toolOutcome{Say: "Not done.", Result: "The user declined on the watch; nothing was done."}
	}
	type outcome struct {
		ok              bool
		text, code, err string
	}
	ch := make(chan outcome, 1)
	a.ext.InvokePlugin(plugin.UUID, action.Name, in.Args, func(ok bool, text, code, err string) { ch <- outcome{ok, text, code, err} })
	o, werr := waitHost(ctx, ch, invokeWait)
	if werr != "" {
		o.err = werr
	}
	a.ext.Logf("tools: action %s/%s ok=%t code=%s err=%q", plugin.Name, action.Name, o.ok, o.code, o.err)
	switch {
	case o.err == noAnswer || !o.ok && o.code == "TIMEOUT":
		// Given up on, not refused: the plugin may still be doing it, so asking again could do it twice.
		return failed("No answer yet: it may still happen.")
	case o.err != "":
		return failed(hostError("do that", o.err, pluginsOffHint))
	case !o.ok:
		return failed("Couldn't do that: " + strings.TrimSpace(o.text))
	}
	if c := strings.TrimSpace(in.Confirmation); c != "" {
		return said(c)
	}
	if t := strings.TrimSpace(o.text); t != "" {
		return said(t)
	}
	return said("Done.")
}

// confirm posts a card with Do it / Cancel and waits for the press: anything else (Cancel, no answer within
// confirmWait, a cancelled question) is a no. The card goes once it is answered.
func (a *assistant) confirm(ctx context.Context, question, detail string) bool {
	ch := make(chan bool, 1)
	a.mu.Lock()
	a.confirmSeq++
	id := fmt.Sprint(a.confirmSeq)
	if a.confirms == nil {
		a.confirms = map[string]chan bool{}
	}
	a.confirms[id] = ch
	a.mu.Unlock()
	card := confirmCard(id, question, detail)
	a.ext.Notify(card)
	defer func() {
		a.mu.Lock()
		delete(a.confirms, id)
		a.mu.Unlock()
		a.ext.Close(uuid5(replaceIDNamespace, card.ReplaceID))
	}()
	select {
	case yes := <-ch:
		return yes
	case <-time.After(confirmWait):
		return false
	case <-ctx.Done():
		return false
	}
}

// answerConfirm delivers a press on confirmation card id.
func (a *assistant) answerConfirm(id string, yes bool) {
	a.mu.Lock()
	ch := a.confirms[id]
	a.mu.Unlock()
	if ch == nil {
		a.ext.Logf("confirm: card %s is no longer waiting", id)
		return
	}
	select {
	case ch <- yes:
	default:
	}
}

type timerInput struct {
	Minutes      float64 `json:"minutes"`
	Label        string  `json:"label"`
	Confirmation string  `json:"confirmation"`
}

// maxTimer is the longest timer: anything longer is a reminder at a time.
const maxTimer = 24 * time.Hour

func (a *assistant) setTimer(ctx context.Context, raw json.RawMessage) toolOutcome {
	var in timerInput
	if json.Unmarshal(raw, &in) != nil {
		return failed("Couldn't set the timer: unreadable request")
	}
	d := time.Duration(in.Minutes * float64(time.Minute)).Round(time.Second)
	if d <= 0 || d > maxTimer {
		return failed("Couldn't set the timer: it must be between a second and 24 hours")
	}
	title := strings.TrimSpace(in.Label)
	if title == "" {
		title = "Timer"
	}
	at := a.now().Add(d)
	if err := a.addReminder(ctx, title, at, ""); err != "" {
		return failed(hostError("set the timer", err, ""))
	}
	conf := strings.TrimSpace(in.Confirmation)
	if conf == "" {
		conf = "Timer set, until {due}."
	}
	return said(todoConfirmation(conf, at.Format("15:04")))
}

type reminderInput struct {
	Title        string `json:"title"`
	At           string `json:"at"`
	Note         string `json:"note"`
	Confirmation string `json:"confirmation"`
	Lang         string `json:"lang"`
}

func (a *assistant) setReminder(ctx context.Context, raw json.RawMessage) toolOutcome {
	var in reminderInput
	if json.Unmarshal(raw, &in) != nil || strings.TrimSpace(in.Title) == "" {
		return failed("Couldn't set the reminder: no title")
	}
	now := a.now()
	due, ok := parseDue(in.At, now.Location())
	if !ok || due.allDay {
		a.ext.Logf("reminder: unclear time %q", in.At)
		return failed("Couldn't set the reminder: unclear time")
	}
	if due.past(now) {
		a.ext.Logf("reminder: past time %s", due.wire())
		return failed("Couldn't set the reminder: that time has passed")
	}
	at := due.t
	if at.Before(now) {
		at = now // within pastGrace: buzz now rather than refuse "at five" said at 17:00:40
	}
	if err := a.addReminder(ctx, strings.TrimSpace(in.Title), at, strings.TrimSpace(in.Note)); err != "" {
		return failed(hostError("set the reminder", err, ""))
	}
	conf := strings.TrimSpace(in.Confirmation)
	if conf == "" {
		conf = "Reminder set: " + strings.TrimSpace(in.Title) + ", {due}."
	}
	return said(todoConfirmation(conf, due.words(now, todoLanguage(a.cfg.Language, in.Lang))))
}

// addReminder puts the pin on the watch and returns the daemon's error, "" when it is there.
func (a *assistant) addReminder(ctx context.Context, title string, at time.Time, note string) string {
	type outcome struct{ item, err string }
	ch := make(chan outcome, 1)
	a.ext.AddReminder(title, at, note, func(item, err string) { ch <- outcome{item, err} })
	o, werr := waitHost(ctx, ch, hostWait)
	if werr != "" {
		o.err = werr
	}
	a.ext.Logf("reminder: at=%s item=%s err=%q", at.Format(time.RFC3339), o.item, o.err)
	return o.err
}

type noteInput struct {
	Text         string `json:"text"`
	Confirmation string `json:"confirmation"`
}

// addNote appends the note to notes_dir/YYYY-MM-DD.md under a "## HH:MM" heading, a file per day (as a
// notes app's daily notes); the directory is made 0700, the file 0600.
func (a *assistant) addNote(raw json.RawMessage) toolOutcome {
	var in noteInput
	if json.Unmarshal(raw, &in) != nil || strings.TrimSpace(in.Text) == "" {
		return failed("Couldn't save the note: it is empty")
	}
	now := a.now()
	path, err := appendNote(a.cfg.NotesDir, now, strings.TrimSpace(in.Text))
	if err != nil {
		a.ext.Logf("note: %v", err)
		return failed("Couldn't save the note: " + err.Error())
	}
	a.ext.Logf("note: appended to %s", path)
	conf := strings.TrimSpace(in.Confirmation)
	if conf == "" {
		conf = "Noted."
	}
	return said(conf)
}

func appendNote(dir string, now time.Time, text string) (string, error) {
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return "", err
	}
	path := filepath.Join(dir, now.Format("2006-01-02")+".md")
	f, err := os.OpenFile(path, os.O_APPEND|os.O_CREATE|os.O_WRONLY, 0o600)
	if err != nil {
		return "", err
	}
	_, werr := fmt.Fprintf(f, "## %s\n\n%s\n\n", now.Format("15:04"), text)
	if cerr := f.Close(); werr == nil {
		werr = cerr
	}
	return path, werr
}

type replyInput struct {
	Text string `json:"text"`
}

// replyGuardFor is how long after a reply_to_notification a reply of the same text reaching the assistant
// itself counts as one it sent to its own card.
const replyGuardFor = 5 * time.Second

// replyToNotification replies to what the watch showed when the Assistant app opened (the daemon keeps
// the last reports, so the notification the app was opened over), and says whose it was. A reply that
// lands on one of the assistant's own cards is dropped instead of being asked as a question.
func (a *assistant) replyToNotification(ctx context.Context, j *job, raw json.RawMessage) toolOutcome {
	var in replyInput
	if json.Unmarshal(raw, &in) != nil || strings.TrimSpace(in.Text) == "" {
		return failed("Couldn't reply: nothing to send")
	}
	text := strings.TrimSpace(in.Text)
	if j == nil || j.origin != originApp {
		return failed("Open the Assistant app over the notification to reply to it.")
	}
	a.mu.Lock()
	at := a.appOpenedAt
	a.replyGuard, a.replyGuardUntil, a.replySelf = text, time.Now().Add(replyGuardFor+hostWait), false
	a.mu.Unlock()
	type outcome struct{ result, title, err string }
	ch := make(chan outcome, 1)
	a.ext.ReplyToDisplayed(text, at, func(result, title, err string) { ch <- outcome{result, title, err} })
	o, werr := waitHost(ctx, ch, hostWait)
	if werr != "" {
		o.err = werr
	}
	a.mu.Lock()
	self := a.replySelf
	a.replyGuardUntil = time.Now().Add(replyGuardFor)
	a.mu.Unlock()
	a.ext.Logf("reply: result=%s err=%q self=%t", o.result, o.err, self)
	switch {
	case o.err != "":
		return failed(hostError("reply", o.err, ""))
	case self:
		return failed("The watch showed one of Claude's cards: open the notification to answer, then the Assistant app.")
	case o.result == "sent" && o.title != "":
		return said(fmt.Sprintf("Replied to %s: %s", fontSafe(o.title), text))
	case o.result == "sent":
		return said("Replied: " + text)
	case o.result == "none":
		return failed("No notification was on the watch. Replying needs stoandl's Settings → Notifications → " +
			"Tell stoandl what's on screen (PebbleOS 4.40+).")
	case o.result == "not_replyable":
		return failed("That notification can't be replied to.")
	case o.result == "unsupported":
		return failed("This stoandl can't reply to notifications.")
	}
	return failed("Couldn't send the reply.")
}

// ownReply says whether a reply to one of the assistant's cards is one reply_to_notification just sent there
// (then it is dropped, not asked).
func (a *assistant) ownReply(text string) bool {
	a.mu.Lock()
	defer a.mu.Unlock()
	if a.replyGuard == "" || time.Now().After(a.replyGuardUntil) || strings.TrimSpace(text) != a.replyGuard {
		return false
	}
	a.replySelf = true
	return true
}
