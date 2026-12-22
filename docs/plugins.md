# Plugins

Plugins are the official Pebble app's newer extension point (app v1.14+, still marked experimental
upstream): phone-side **sources** of data any watchface or watchapp can read (`weather/location`,
`music/track`, `phone/phone_state`, …) and **actions** they can trigger (`set_on`, `next_track`, …), behind a
permission system. stoandl runs them on the computer the watch is paired with. Upstream's preview
documentation describes the API for developers: `test-apps/plugins.md` in
[coredevices/libpebble3](https://github.com/coredevices/libpebble3).

Off by default: `plugins.enabled = false` (`stoandl daemon set plugins.enabled true`, or the GUI's
Settings → Plugins). While it is off no plugin code runs and nothing is fetched for one (upstream removed
this switch in `bf66a5be`; the fork keeps it). Turning it on also turns on **app permissions** for every
watchapp's PKJS: its XHRs (every redirect hop) and `WebSocket`s then need the app's network permission,
and the watch microphone its microphone permission. While plugins are off every permission is allowed
**except the watch microphone**: an app's microphone audio stream is refused, and so is local microphone
capture on PebbleOS 4.43+ (`mic_capture_*`, SDK 111), which the watch itself grants per app from a
permissions word stoandl sends with the app (AppDB, protocol capability bit 27): with plugins off it is
always 0. Once Allowed, a capturing app works without a reinstall (only the word is re-sent), and `perms
deny` takes it back. The same word carries health bits (enforced / granted), which the watch acts on from PebbleOS
v4.48.0 (`f29e0fb56`): an app that declares Health gets no health data until it is allowed, and with plugins
off no bits are sent ([TESTING.md §5.85j](../TESTING.md)).

## What provides plugins

| Kind | What | Where it comes from |
|---|---|---|
| Built-in | **Weather** (`weather/location`, the official app's contract: now, today's high/low/feels-like and condition, plus the hourly and daily series, UV, precipitation, wind, humidity, sunrise/sunset and the place's UTC offset whenever the forecast carries them; reads what stoandl's weather sync fetched, no extra requests: 48 hours and 7 days from Open-Meteo, labelled in the watch's temperature unit. Upstream removed `weather/hour`: the hours are the `hourly_*` series), **Music** (`music/track`, play/pause/skip; the MPRIS bridge), **Calendar** (`calendar/event`; the calendar sync, cached between syncs), **Phone** (`phone/phone_state`: battery, Wi-Fi/cellular, cell generation; UPower, NetworkManager, ModemManager), **Watch Settings** and **Watch State** (launch apps; a Quick Launch action only on a watch that has it), **Find My Phone** (`phone/find_my_phone` rings this device while subscribed, plus `ring`/`stop` actions; the freedesktop alarm sound through `pw-play`/`paplay` and a desktop notification with Stop, at most 60 s), **Preferences** (`preferences/units`, `preferences/complications`, `preferences/weather_location`: [below](#preferences)) | stoandl / libpebble3 |
| App | the `plugin.js` a `.pbw` ships (or a plugin-only `.pbw`), run in GraalJS with `fetch`, `WebSocket`, `navigator.geolocation`, `localStorage` and `Pebble.secureStorage` | `stoandl apps install x.pbw` |
| Extension | an extension that declares a `plugin` block serves sources and actions over its JSON-RPC pipe ([extensions.md](extensions.md#serving-plugin-sources-and-actions)) | `stoandl ext install` |

## Preferences

The built-in **Preferences** plugin is where watchfaces built with the newer SDK read how you want things shown,
as in the official app. Nothing is fetched for it.

- `preferences/units`: one instance with `locale` (the connected watch's language, else this machine's),
  `temperature` (`°C`/`°F`, the unit weather is sent in: the watch's Temperature setting on PebbleOS 4.45+,
  else its distance units), `distance` (`km`/`mi`), `wind_speed` (the watch's wind unit), `pressure`
  (`hPa`/`inHg`), `precipitation` (`mm`/`in`) and `clock` (`12h`/`24h`, the watch's 24h setting).
- `preferences/complications`: the readings you want in a face's complication slots, `plugins.complications`
  in `stoandl.conf` (Settings → Apps & plugins → *Complication slots*): up to five
  `category/item[index].property` entries, `-` for an empty slot. Each set slot is one instance, its position
  the instance id (`category`, `item`, `index`, `property`); an empty slot is none. The default is the official
  app's four: `weather/location[0].temperature, phone/phone_state[0].battery_level,
  calendar/event[0].starts_at, weather/location[0].condition`.
- `preferences/weather_location`: the places weather sync forecasts for, the current location first (`name`,
  `latitude`, `longitude` and `current`), keyed as the Weather plugin keys its instances. Only an app holding
  the **Location** permission may read it, and it is empty while weather sync is off.

```sh
stoandl plugins read preferences/units
stoandl daemon set plugins.complications 'weather/location[0].temperature, -, calendar/event[0].title'
```

_Implemented — to be tested ([TESTING.md §5.92](../TESTING.md))._ Off-device: `PreferencesPluginTest`.

## Preferred plugins

When more than one plugin serves a source (a weather plugin from a `.pbw` beside the built-in Weather), an app
that reads or subscribes to it without naming a plugin gets the built-in one, else the first by name, unless
you chose one: `plugins.preferred` in `stoandl.conf`, one `category/item=<plugin uuid>` entry per source (the
GUI's Apps & Faces → Plugins → *Preferred plugins* picks by name; `stoandl plugins list` shows each plugin's
uuid and the sources it is preferred for). stoandl writes it over libpebble3's own copy at start and on every
change, so the choice is in `stoandl.conf` and goes with `backup`/`restore`.

`weather/location`'s choice also decides where the watch's **Weather app and timeline pins** come from, as in the
official app: each sync reads the plugin once (45 s at most; it learns the places from
`preferences/weather_location`, published before the read) and sends its forecast for every place it has (converted to the watch's
temperature unit, wind to mph: the v3 record, and the v4 days, hours, UV, wind, humidity and UTC offset it
gives). A place it lacks, or one whose instance misses the current temperature and `condition_code` or two
complete days (`daily_high`, `daily_low`, `daily_condition_code`, `daily_sunrise`, `daily_sunset`), and every
place when the read fails, comes from Open-Meteo as before. Which places it has is known only once it answers, so every place, an
Open-Meteo one too, waits for the read: a plugin that is slow or never answers holds each sync's push up to
those 45 s. The log's `Weather updated` line names the source of
each place. The built-in Weather plugin can't be the provider (it serves what weather sync wrote, so choosing it
means Open-Meteo); an app asking it by name then gets the provider's forecast as weather sync sent it. Weather sync itself still needs
`weather.enabled`; the plugin's own requests go under its network permission.

```sh
stoandl daemon set plugins.preferred 'weather/location=<uuid from stoandl plugins list>'
```

_Implemented — to be tested ([TESTING.md §5.93](../TESTING.md))._ Off-device: `PluginWeatherTest`,
`WeatherProviderTest`, `PreferredSourcesTest`.

## Permissions

Apps declare what they need in their `package.json` (`usesPermissions`); older apps keep what they had.
When an app needs an answer, stoandl asks on the **watch** (a notification with Allow / Deny) and the
**desktop** (a notification with the same buttons) unless `alerts.permissions = false`; the GUI's Apps
page shows the request too, and so does `stoandl perms`. Until answered, the app is refused. When apps
have to ask is `plugins.permission_policy` (`ask_if_exfiltrating` by default: only when the data could
leave this machine). One kind is asked whatever the policy, even Never: **dangerous** permissions, today
your notifications (`Notifications`).

A manifest can say why it wants each permission and whether the app needs it to work (**required**) or
only for a feature (**optional**). The desktop prompt, `perms list` and the GUI show the reason and the
tag; an app that says neither shows no tag (that's not the same as optional). A required permission is
asked the first time the app runs; an optional one waits until the app uses it.

Only a running app's requests are prompted. The prompt outlives its app by a little: one from an app that
stopped (a watchface's PKJS, a plugin read, often running for a second) stays up on the watch and the
desktop until 5 minutes after it appeared, and answering it there still decides it. It goes at once when
answered elsewhere or put off. A prompt lists every request on the desktop; on the watch, a list too long
for it ends in "and N more — answer in stoandl" and offers only Deny. A request from an app that has since closed stays waiting:
`stoandl perms` lists it (`[not running]`), and the GUI shows it as a banner and an "asks permission" chip
on the app's row. **Later** (`perms later`) stops asking about a request without deciding it: no more
prompts or banners, the app stays refused, and the app's permission page still offers Allow / Deny.

`perms list` (and the GUI's per-app Permissions dialog) shows each permission's effective status:
`granted` / `denied` (you decided), `auto` (undecided, but the policy allows it), `waiting` (undecided, the
app has to ask) or `blocked` (refused whatever was decided: Legacy PebbleKit switched off, or global
internet for an app that declares its domains).

```sh
stoandl perms                       # requests waiting for an answer (every app, running or not)
stoandl perms list Stocks           # what an app asked for, with its effective status, reason and tag
stoandl perms allow Stocks Internet/query1.finance.yahoo.com
stoandl perms reset Stocks Location # back to undecided (and asked again)
stoandl perms later Stocks          # stop asking about Stocks' waiting requests for now
stoandl perms usage 7               # what each app sent and received in 7 days, per domain, the mobile share
```

**Data usage** is recorded for every app whether plugins are on or off: its PKJS XHRs and WebSockets, its
plugins' XHRs and the weather stoandl answers for it, per domain (the real one) and per day, kept 30 days.
Extensions and stoandl's own syncs aren't counted. The mobile share is what went over a cellular connection,
which needs NetworkManager to tell. The GUI shows it under Apps & Faces → *Data usage* and in each app's
Permissions dialog.

An app's **settings page** is held to the same permission. It loads only from a host the app may reach
(every redirect too) and the request is recorded like any other: a page whose own host isn't allowed opens
nothing, a redirect to such a host shows the `perms allow` line to run. For an app that declares its domains
the browser enforces them through a `Content-Security-Policy`: the page's fetches, `WebSocket`s, frames, form
posts, scripts, styles and fonts may go only to the granted domains and their subdomains and the page's own
host, on any port (workers are refused, WebRTC taken away, and navigations, `window.open` and links to other
hosts cancelled; a page script can still get around the last two, so it holds honest pages, not hostile ones).
A page that pulls its scripts or fonts from a CDN needs that host granted (`perms allow <app> Internet/<cdn
host>`), then the settings opened again. Apps allowed every host load as before. A pbw's own settings page
gets `Pebble.openUrl(url)`, which opens an http(s) link in a new tab after the browser asks.

Plugins' `Pebble.secureStorage` lives in the keyring (else the 0600 `secrets` file next to stoandl.conf),
out of backups, and is deleted with the app.

## Trying them

```sh
stoandl plugins                     # what is installed
stoandl plugins read weather/location
stoandl plugins invoke Music set_playing '{"on":false}'
stoandl plugins log Stocks           # what Stocks had plugins do (newest first, failures with their error)
stoandl config Stocks               # an app's own settings page (it can talk to its plugin while open)
```

The CLI and the GUI read and invoke as the host, without an app's permission checks; so do extensions,
through `listPlugins`, `readPlugin` and `invokePlugin` ([extensions.md](extensions.md#listplugins-readplugin-invokeplugin-the-plugins-as-the-host)),
which the [assistant](assistant.md#tools) uses to answer from these sources and, confirmed on the wrist, run
their actions.

The official app's example plugins (stocks, met-weather, hue, …) can be packed into `.pbw`s without the
Pebble SDK with upstream's `scripts/pack-plugin-pbw.py`.

### The plugin host API

A `.pbw`'s plugin gets the official app 2.0's host calls: `Pebble.showNotification(…)` (needs the app's
**ShowNotifications** permission), `Pebble.insertTimelinePin(…)` / `deleteTimelinePin(id)` (**Timeline**; a pin's
actions can run the plugin's own actions), `Pebble.subscribeSource(…)` (another plugin's source, from inside its
own source handler, at most 8), `Pebble.refreshSources(…)`, and sources served as **series** (values at a
fixed step from a start time) with the subscriber's **limit** on how many instances it wants. A plugin's
notification goes straight into the watch's notification list, not through the desktop bridge. The fork gives
every plugin notification a Dismiss action (upstream gives none, and PebbleOS offers Dismiss only when the
notification carries it); dismissing it on the wrist marks the item read, as for any notification, and closes
nothing on the desktop.
Off-device: fork `JsEngineTest`, `JsPluginHostTest`, `RemoteTimelineEmulatorTest`; daemon `DismissalSyncTest`. _Implemented — to be tested ([TESTING.md 5.77t](../TESTING.md))._

## OAuth sign-in (bring your own app)

Plugins that sign in with `Pebble.oauth` (the Todoist, TickTick and Notion examples) go through the official
app store's broker there, which stoandl can't use. Instead, register an OAuth app with the provider yourself
(a developer console, a minute's work), with the redirect address `http://127.0.0.1:47811/oauth` (any
free port), and describe it in `~/.config/stoandl/oauth/<slug>.conf`, the slug being the connector name the
plugin declares (`"oauth": {"todoist": {}}`):

```
client_id = …
client_secret = …        # if the provider issues one (keep this file private: chmod 600)
authorize_url = https://todoist.com/oauth/authorize
token_url = https://todoist.com/oauth/access_token
redirect_uri = http://127.0.0.1:47811/oauth
scope = data:read_write
```

When the plugin signs in, stoandl opens the provider's page in the browser (and a desktop notification with
the link), takes the answer on that loopback address (PKCE), keeps the refresh token in the keyring and hands
the plugin the access token, as the broker would. No connector file, no sign-in.

## What doesn't work (yet)

- **Web sign-in** from a settings page (`Pebble.webSignIn`).
- The app store's Plugins section: install `.pbw`s yourself.
