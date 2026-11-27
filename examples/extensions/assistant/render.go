package main

import (
	"bytes"
	"encoding/json"
	"sort"
	"strconv"
	"strings"
	"time"
	"unicode"
)

// A source envelope as readPlugin answers it (docs/plugins.md): instances, each a map of property → shape →
// payload.
type sourceEnvelope struct {
	Instances []struct {
		InstanceID string                                `json:"instanceId"`
		Properties map[string]map[string]json.RawMessage `json:"properties"`
	} `json:"instances"`
}

// maxInstances caps what one read puts in the prompt (a source with many instances, such as calendar events).
const maxInstances = 20

// orderedObject marshals as a JSON object with its keys in insertion order: a series reads in time order.
type orderedObject struct {
	keys []string
	vals []any
}

func (o *orderedObject) set(k string, v any) { o.keys = append(o.keys, k); o.vals = append(o.vals, v) }

func (o orderedObject) MarshalJSON() ([]byte, error) {
	var b bytes.Buffer
	b.WriteByte('{')
	for i, k := range o.keys {
		if i > 0 {
			b.WriteByte(',')
		}
		kj, _ := json.Marshal(k)
		b.Write(kj)
		b.WriteByte(':')
		vj, err := json.Marshal(o.vals[i])
		if err != nil {
			return nil, err
		}
		b.Write(vj)
	}
	b.WriteByte('}')
	return b.Bytes(), nil
}

// renderForModel is what Claude gets from a read: per instance its id and one reading per property, times
// in wall-clock time (the place's own utc_offset when the source has one, else loc), so Claude quotes a
// time instead of working it out. A series with start and stepSec becomes "Friday 2026-11-27 14:00" → value
// in time order (upstream's ModelTimeRendering); icons and images are dropped. instance, if set, keeps only
// that instance.
func renderForModel(raw json.RawMessage, instance string, loc *time.Location) (string, error) {
	var env sourceEnvelope
	if err := json.Unmarshal(raw, &env); err != nil {
		return "", err
	}
	var out []orderedObject
	for _, in := range env.Instances {
		if instance != "" && in.InstanceID != instance {
			continue
		}
		if len(out) == maxInstances {
			break
		}
		zone := loc
		if z := utcOffsetZone(in.Properties["utc_offset"]); z != nil {
			zone = z
		}
		var o orderedObject
		o.set("id", in.InstanceID)
		names := make([]string, 0, len(in.Properties))
		for k := range in.Properties {
			names = append(names, k)
		}
		sort.Strings(names)
		for _, name := range names {
			if v, ok := propertyValue(in.Properties[name], zone); ok {
				o.set(name, v)
			}
		}
		out = append(out, o)
	}
	b, err := json.Marshal(map[string]any{"instances": out})
	return string(b), err
}

// utcOffsetZone is the zone of a utc_offset property (minutes, numericValue), nil without one.
func utcOffsetZone(shapes map[string]json.RawMessage) *time.Location {
	var n struct {
		Value *float64 `json:"value"`
	}
	if raw, ok := shapes["numericValue"]; !ok || json.Unmarshal(raw, &n) != nil || n.Value == nil {
		return nil
	}
	return time.FixedZone("", int(*n.Value*60))
}

// propertyValue is one property's reading: a series, else its number with the unit, text, timestamp or boolean.
func propertyValue(shapes map[string]json.RawMessage, zone *time.Location) (any, bool) {
	if raw, ok := shapes["series"]; ok {
		if v, ok := seriesValue(raw, zone); ok {
			return v, true
		}
	}
	var n struct {
		Value *float64 `json:"value"`
		Unit  string   `json:"unit"`
	}
	if raw, ok := shapes["numericValue"]; ok && json.Unmarshal(raw, &n) == nil && n.Value != nil {
		return formatNumber(*n.Value, n.Unit), true
	}
	for _, shape := range []string{"shortText", "longText"} {
		var t struct {
			Text *string `json:"text"`
		}
		if raw, ok := shapes[shape]; ok && json.Unmarshal(raw, &t) == nil && t.Text != nil {
			return *t.Text, true
		}
	}
	var ts struct {
		Value *int64 `json:"value"`
	}
	if raw, ok := shapes["timestamp"]; ok && json.Unmarshal(raw, &ts) == nil && ts.Value != nil {
		return formatMoment(time.Unix(*ts.Value, 0).In(zone)), true
	}
	var bo struct {
		Value *bool `json:"value"`
	}
	if raw, ok := shapes["boolean"]; ok && json.Unmarshal(raw, &bo) == nil && bo.Value != nil {
		return *bo.Value, true
	}
	return nil, false
}

type seriesShape struct {
	Start        *int64 `json:"start"`
	StepSec      int64  `json:"stepSec"`
	NumericValue *struct {
		Values []*float64 `json:"values"`
		Unit   string     `json:"unit"`
	} `json:"numericValue"`
	ShortText *struct {
		Values []*string `json:"values"`
	} `json:"shortText"`
	LongText *struct {
		Values []*string `json:"values"`
	} `json:"longText"`
	Timestamp *struct {
		Values []*int64 `json:"values"`
	} `json:"timestamp"`
}

// seriesValue renders a series: keyed by local time when it has start and stepSec, else a list.
func seriesValue(raw json.RawMessage, zone *time.Location) (any, bool) {
	var s seriesShape
	if json.Unmarshal(raw, &s) != nil {
		return nil, false
	}
	var points []any
	switch {
	case s.ShortText != nil:
		for _, v := range s.ShortText.Values {
			points = append(points, strOrNil(v))
		}
	case s.LongText != nil:
		for _, v := range s.LongText.Values {
			points = append(points, strOrNil(v))
		}
	case s.NumericValue != nil:
		for _, v := range s.NumericValue.Values {
			if v == nil {
				points = append(points, nil)
			} else {
				points = append(points, formatNumber(*v, s.NumericValue.Unit))
			}
		}
	case s.Timestamp != nil:
		for _, v := range s.Timestamp.Values {
			if v == nil {
				points = append(points, nil)
			} else {
				points = append(points, formatMoment(time.Unix(*v, 0).In(zone)))
			}
		}
	default:
		return nil, false
	}
	if s.Start == nil || s.StepSec <= 0 {
		return points, true
	}
	var o orderedObject
	for i, p := range points {
		t := time.Unix(*s.Start+int64(i)*s.StepSec, 0).In(zone)
		switch {
		case s.StepSec%86400 == 0:
			o.set(t.Format("Monday 2006-01-02"), p)
		case s.StepSec%60 == 0:
			o.set(t.Format("Monday 2006-01-02 15:04"), p)
		default:
			o.set(t.Format("Monday 2006-01-02 15:04:05"), p)
		}
	}
	return o, true
}

func strOrNil(s *string) any {
	if s == nil {
		return nil
	}
	return *s
}

// formatMoment spells out a timestamp, to the second only when it has seconds.
func formatMoment(t time.Time) string {
	if t.Second() == 0 {
		return t.Format("Monday 2006-01-02 15:04")
	}
	return t.Format("Monday 2006-01-02 15:04:05")
}

// formatNumber is a reading with its unit: "12 km", "21°C", "0.5 mm".
func formatNumber(v float64, unit string) string {
	n := strconv.FormatFloat(v, 'f', -1, 64)
	switch {
	case unit == "":
		return n
	case unicode.IsLetter([]rune(unit)[0]) || unicode.IsDigit([]rune(unit)[0]):
		return n + " " + unit
	default:
		return n + strings.TrimSpace(unit)
	}
}
