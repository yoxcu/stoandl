@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class, kotlin.ExperimentalUnsignedTypes::class)

package de.yoxcu.stoandl.pebble

import de.yoxcu.stoandl.dbus.KClockMonitor
import de.yoxcu.stoandl.dbus.kclockCountdown
import de.yoxcu.stoandl.dbus.kclockRing
import de.yoxcu.stoandl.dbus.FreedesktopNotifications
import de.yoxcu.stoandl.dbus.NotificationEvent
import de.yoxcu.stoandl.dbus.IncomingNotification
import de.yoxcu.stoandl.dbus.firstImageSrc
import de.yoxcu.stoandl.dbus.markupToPlainText
import de.yoxcu.stoandl.imaging.ImageSource
import de.yoxcu.stoandl.calls.ChatControl
import de.yoxcu.stoandl.calls.ModemChatPlatform
import de.yoxcu.stoandl.dbus.ModemManagerCallMonitor
import de.yoxcu.stoandl.dbus.NeoChatCallMonitor
import de.yoxcu.stoandl.dbus.MprisMusicControl
import de.yoxcu.stoandl.dbus.TimedateTimeChanged
import de.yoxcu.stoandl.calls.CallArbiter
import de.yoxcu.stoandl.calls.CallKey
import de.yoxcu.stoandl.calls.CallSource
import de.yoxcu.stoandl.calls.MissedCallLog
import de.yoxcu.stoandl.calls.TEST_CALL
import de.yoxcu.stoandl.calls.showsCallOf
import de.yoxcu.stoandl.calls.DndCallFilter
import de.yoxcu.stoandl.config.ConfigStore
import de.yoxcu.stoandl.config.ConfigParse
import de.yoxcu.stoandl.config.ConfigField
import de.yoxcu.stoandl.config.GUI_CONFIG_FIELDS
import de.yoxcu.stoandl.config.SYNC_SERVICE_KEYS
import de.yoxcu.stoandl.config.configEnvironment
import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.config.applyGuiConfig
import de.yoxcu.stoandl.config.guiConfigField
import de.yoxcu.stoandl.config.StoandlConfig.WeatherLocationSource
import de.yoxcu.stoandl.config.ConfigApply
import de.yoxcu.stoandl.config.changedConfigFields
import de.yoxcu.stoandl.config.fileEdits
import de.yoxcu.stoandl.notification.AppNamePlacements
import de.yoxcu.stoandl.notification.ChatMutes
import de.yoxcu.stoandl.notification.GlobalMute
import de.yoxcu.stoandl.notification.desktopChat
import de.yoxcu.stoandl.notification.isSpacebar
import de.yoxcu.stoandl.notification.NotificationFilters
import de.yoxcu.stoandl.notification.NotificationImageStore
import de.yoxcu.stoandl.notification.bannerTitleFor
import de.yoxcu.stoandl.notification.isNeoChat
import de.yoxcu.stoandl.notification.isNeoChatRing
import de.yoxcu.stoandl.notification.neoChatTitle
import de.yoxcu.stoandl.power.DisplayState
import de.yoxcu.stoandl.power.NoWakeups
import de.yoxcu.stoandl.power.QuietTimeLink
import de.yoxcu.stoandl.power.ScreenState
import de.yoxcu.stoandl.power.SessionLock
import de.yoxcu.stoandl.power.SleepGuard
import de.yoxcu.stoandl.power.WakeOnWatch
import de.yoxcu.stoandl.power.delayUntilWallClock
import de.yoxcu.stoandl.power.delayWallClock
import de.yoxcu.stoandl.util.ConfFile
import de.yoxcu.stoandl.util.CacheDirs
import de.yoxcu.stoandl.util.stoandlHttpClient
import de.yoxcu.stoandl.weather.ktorPassThrough
import de.yoxcu.stoandl.weather.YahooWeatherInterceptor
import de.yoxcu.stoandl.weather.PkjsPlaces
import de.yoxcu.stoandl.weather.OpenWeather25Interceptor
import de.yoxcu.stoandl.weather.OpenMeteoNow
import de.yoxcu.stoandl.weather.NominatimReverseGeocoder
import de.yoxcu.stoandl.ext.ExtensionPluginHost
import de.yoxcu.stoandl.plugin.LocalPluginOAuth
import de.yoxcu.stoandl.plugin.PermissionPrompter
import de.yoxcu.stoandl.plugin.escapeMarkup
import de.yoxcu.stoandl.plugin.PhoneState
import de.yoxcu.stoandl.plugin.PluginSecretStore
import de.yoxcu.stoandl.plugin.PluginControl
import de.yoxcu.stoandl.plugin.PreferencesPlugin
import de.yoxcu.stoandl.plugin.PreferredSources
import de.yoxcu.stoandl.plugin.projectPreferredSources
import de.yoxcu.stoandl.plugin.WeatherPlugin
import de.yoxcu.stoandl.voice.ModelKind
import de.yoxcu.stoandl.voice.StoandlTranscriptionProvider
import de.yoxcu.stoandl.voice.VoiceBackends
import de.yoxcu.stoandl.voice.VoiceControl
import de.yoxcu.stoandl.voice.VoiceModels
import de.yoxcu.stoandl.voice.VoiceNotes
import de.yoxcu.stoandl.voice.tts.ResidentPiper
import de.yoxcu.stoandl.voice.tts.TtsBackends
import de.yoxcu.stoandl.voice.tts.TtsService
import de.yoxcu.stoandl.debug.DebugControl
import de.yoxcu.stoandl.developer.DeveloperControl
import de.yoxcu.stoandl.dnd.DndSync
import de.yoxcu.stoandl.dnd.HostDndReader
import de.yoxcu.stoandl.dnd.detectHostDnd
import de.yoxcu.stoandl.ext.ExtensionManager
import io.rebble.libpebblecommon.chat.UnsupportedChatPlatform
import io.rebble.libpebblecommon.database.entity.BoolWatchPref
import io.rebble.libpebblecommon.database.entity.EnumWatchPref
import de.yoxcu.stoandl.firmware.FirmwareControl
import de.yoxcu.stoandl.firmware.firmwareCheckLoop
import de.yoxcu.stoandl.language.LanguageAutoUpdate
import de.yoxcu.stoandl.language.LanguageControl
import de.yoxcu.stoandl.notification.NotificationAppsControl
import de.yoxcu.stoandl.icons.AppIconExtractor
import de.yoxcu.stoandl.icons.launcherIconSize
import de.yoxcu.stoandl.icons.oversizedIconNote
import de.yoxcu.stoandl.screenshot.ScreenshotControl
import de.yoxcu.stoandl.support.LogsControl
import de.yoxcu.stoandl.alarms.AlarmPin
import de.yoxcu.stoandl.alarms.ClockKind
import de.yoxcu.stoandl.appearance.AppearanceSync
import de.yoxcu.stoandl.appearance.PortalDesktopAppearance
import de.yoxcu.stoandl.battery.BatteryFullAlert
import de.yoxcu.stoandl.battery.BatteryStore
import de.yoxcu.stoandl.battery.HeartbeatStore
import de.yoxcu.stoandl.datalog.DatalogStore
import de.yoxcu.stoandl.health.HealthExporter
import de.yoxcu.stoandl.health.healthSeries
import de.yoxcu.stoandl.health.healthWindow
import de.yoxcu.stoandl.health.isDayPeriod
import de.yoxcu.stoandl.health.resolveSleepDay
import de.yoxcu.stoandl.weather.DeLocationSource
import de.yoxcu.stoandl.location.GeoClueLocationProvider
import de.yoxcu.stoandl.location.GeoClueProviders
import de.yoxcu.stoandl.location.LiveGeolocation
import de.yoxcu.stoandl.weather.WeatherPlace
import de.yoxcu.stoandl.weather.WeatherSync
import de.yoxcu.stoandl.weather.WeatherPlaces
import de.yoxcu.stoandl.contacts.ContactResolver
import de.yoxcu.stoandl.contacts.DialerNameCache
import de.yoxcu.stoandl.dbus.STOANDL_DESKTOP_ONLY_APP
import de.yoxcu.stoandl.dbus.STOANDL_BUS_NAME
import de.yoxcu.stoandl.dbus.STOANDL_OBJECT_PATH
import de.yoxcu.stoandl.dbus.StoandlControl
import de.yoxcu.stoandl.dbus.sendDesktopNotification
import de.yoxcu.stoandl.dbus.timeSlowCalls
import de.yoxcu.stoandl.util.openSessionBus
import de.yoxcu.stoandl.util.unwrapVariant
import de.yoxcu.stoandl.util.StoandlLibPebble
import de.yoxcu.stoandl.util.watchesNow
import de.yoxcu.stoandl.voice.LibspeexFrameDecoder
import io.rebble.libpebblecommon.connection.DisplayedNotificationReplyResult
import io.rebble.libpebblecommon.database.entity.BaseAction
import io.rebble.libpebblecommon.host.JvmHost
import io.rebble.libpebblecommon.host.JvmLibPebble
import de.yoxcu.stoandl.store.InstallTarget
import de.yoxcu.stoandl.store.InstalledApp
import de.yoxcu.stoandl.store.StoreCatalog
import de.yoxcu.stoandl.store.StoreHttp
import de.yoxcu.stoandl.store.StoreImages
import de.yoxcu.stoandl.store.StoreInstall
import de.yoxcu.stoandl.store.StoreService
import de.yoxcu.stoandl.store.StoreUpdateChecker
import io.rebble.libpebblecommon.host.JvmNotificationActions
import io.rebble.libpebblecommon.host.createJvmLibPebble
import io.rebble.libpebblecommon.packets.blobdb.TimelineItem
import io.rebble.libpebblecommon.plugin.NativePlugin
import io.rebble.libpebblecommon.services.blobdb.TimelineActionResult
import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.calls.Call
import io.rebble.libpebblecommon.connection.CommonConnectedDevice
import de.yoxcu.stoandl.util.connectedDevice
import io.rebble.libpebblecommon.connection.ConnectedPebbleDevice
import io.rebble.libpebblecommon.connection.ConnectedPebbleDeviceInRecovery
import io.rebble.libpebblecommon.connection.ConnectionFailureReason
import io.rebble.libpebblecommon.connection.PebbleBleIdentifier
import io.rebble.libpebblecommon.connection.bt.isBonded
import io.rebble.libpebblecommon.js.PKJSApp
import io.rebble.libpebblecommon.locker.AppType
import io.rebble.libpebblecommon.music.PlaybackState
import io.rebble.libpebblecommon.music.SystemMusicControl
import io.rebble.libpebblecommon.locker.LockerWrapper
import io.rebble.libpebblecommon.WatchConfig
import io.rebble.libpebblecommon.connection.ActiveDevice
import io.rebble.libpebblecommon.connection.BleDiscoveredPebbleDevice
import io.rebble.libpebblecommon.connection.ConnectingPebbleDevice
import io.rebble.libpebblecommon.connection.KnownPebbleDevice
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.entity.CalendarEntity
import io.rebble.libpebblecommon.connection.UserFacingError
import io.rebble.libpebblecommon.connection.TokenProvider
import io.rebble.libpebblecommon.connection.PebbleBtClassicIdentifier
import io.rebble.libpebblecommon.connection.PebbleDevice
import io.rebble.libpebblecommon.connection.bt.createBondClassic
import io.rebble.libpebblecommon.connection.bt.classicBondState
import io.rebble.libpebblecommon.connection.WatchConnector
import io.rebble.libpebblecommon.connection.WatchLinkActivity
import io.rebble.libpebblecommon.connection.WebServices
import io.rebble.libpebblecommon.connection.PhoneCapabilities
import io.rebble.libpebblecommon.connection.PlatformFlags
import io.rebble.libpebblecommon.plugin.PhoneBatteryMonitor
import io.rebble.libpebblecommon.plugin.PhoneNetworkMonitor
import io.rebble.libpebblecommon.database.dao.HealthSettingsEntryRealDao
import io.rebble.libpebblecommon.database.entity.MuteState
import io.rebble.libpebblecommon.database.entity.NotificationAppItem
import io.rebble.libpebblecommon.packets.blobdb.TimelineIcon
import io.rebble.libpebblecommon.js.InjectedPKJSHttpInterceptors
import io.rebble.libpebblecommon.notification.NotificationListenerConnection
import io.rebble.libpebblecommon.packets.DataLoggingOutgoingPacket
import io.rebble.libpebblecommon.packets.ProtocolCapsFlag
import io.rebble.libpebblecommon.metadata.supportsHrm
import io.rebble.libpebblecommon.metadata.WatchColor
import io.rebble.libpebblecommon.metadata.WatchHardwarePlatform
import io.rebble.libpebblecommon.metadata.WatchType
import io.rebble.libpebblecommon.connection.color
import io.rebble.libpebblecommon.services.WatchInfo
import io.rebble.libpebblecommon.services.FirmwareVersion
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlinx.io.files.Path
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.ObjectManager
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.matchrules.DBusMatchRuleBuilder
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import kotlin.random.Random
import kotlin.random.nextUInt
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlin.uuid.Uuid
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import de.yoxcu.stoandl.calendar.CalDavSource
import de.yoxcu.stoandl.calendar.CalendarSource
import de.yoxcu.stoandl.calendar.CalendarSources
import de.yoxcu.stoandl.calendar.DiscoverySource
import de.yoxcu.stoandl.calendar.IcalUrlSource
import de.yoxcu.stoandl.calendar.IcsPathSource
import de.yoxcu.stoandl.calendar.LinuxSystemCalendar
import de.yoxcu.stoandl.calendar.calendarDiscoveryDirs
import de.yoxcu.stoandl.calendar.calindoriCalendars
import de.yoxcu.stoandl.calendar.calindoriSyncLocks
import de.yoxcu.stoandl.calendar.CalendarIconChoice
import de.yoxcu.stoandl.calendar.CalendarMatch
import de.yoxcu.stoandl.calendar.CalendarMemory
import de.yoxcu.stoandl.calendar.calendarIconChoice
import de.yoxcu.stoandl.calendar.resolveCalendar
import de.yoxcu.stoandl.calendar.SourceHealth
import de.yoxcu.stoandl.calendar.NewTodo
import de.yoxcu.stoandl.calendar.TodoDue
import de.yoxcu.stoandl.calendar.TodoWriter
import de.yoxcu.stoandl.secret.FileSecretStore
import de.yoxcu.stoandl.secret.LayeredSecretStore
import de.yoxcu.stoandl.secret.SecretServiceStore
import de.yoxcu.stoandl.secret.SecretStore
import io.rebble.libpebblecommon.calendar.SystemCalendar
import java.io.File

private const val MAX_CONNECTION_ATTEMPTS = 5
// libpebble3 loads its known watches from its database right after init(); startup waits for them (an
// empty list meanwhile would make every known watch look new), logs if it takes longer than the first,
// and gives up (the daemon exits, so its service manager sees it) after the second: a load that failed, a
// database migration that threw, shows only as no list at all.
private val KNOWN_WATCHES_WARN = 10.seconds
private val KNOWN_WATCHES_GIVE_UP = 2.minutes
// WatchPrefsChanged waits for this long without a pref change, so a connect's sync pokes once.
private val WATCH_PREFS_CHANGED_QUIET = 300.milliseconds
// libpebble3's HealthParams BlobDB key for the watch's metric/imperial units (the firmware's own name).
private const val UNITS_DISTANCE_KEY = "unitsDistance"
private const val PAIRING_WINDOW_MS = 120_000L  // 2 minutes
// OpenConfig's flow (launch, PKJS bridge, config URL) ends by this, a second inside its 20 s reply; the bridge
// wait leaves the URL request at least the reserve.
private const val CONFIG_DEADLINE_MS = 19_000L
private const val CONFIG_URL_RESERVE_MS = 4_000L
// A monitored window (Pair/Repair) resolves this long after its gate closes, so a bond already under way
// when discovery stops is still reported as paired.
private const val PAIRING_MONITOR_GRACE_MS = 10_000L
// How long the phone-side numeric-comparison confirmation waits for the user (ConfirmPairing) before
// declining. BlueZ agent calls are user-interactive, so it tolerates this human-scale wait.
private const val PAIRING_CONFIRM_TIMEOUT_MS = 60_000L
// PairStatus notes shown in place of the bare `pending:` while an open pairing window can't discover
// anything, so `watch pair` and the GUI say why instead of timing out silently (showPairingScanPause).
private const val PAIRING_PAUSED_BT_OFF = "pending:Discovery paused — Bluetooth is off. Turn it on to pair."
private const val PAIRING_PAUSED_BLE_BUSY = "pending:BLE scan paused — "   // + "<watch> is connecting …"
// A host that suspends with the display off (a deep-sleeping phone) stops the window's discovery for every
// suspend (beforeSleep) and, if it drops links at suspend, a pairing in progress with it.
private const val PAIRING_PAUSED_SLEPT =
    "pending:Searching again — the phone slept, which pauses discovery. Keep it awake (e.g. the screen on) until the watch is found."

/** Allows pairing with unbonded watches only while the window is open — the scans, and the pairing
 *  agent's answers (see `mayPair`): outside a window every pairing request is refused. The window is
 *  only ever opened by an explicit, time-limited user request (Pair/Repair over D-Bus, a notification's
 *  Pair/Re-pair button), which is why its scans don't depend on the display (see [PebbleIntegration]'s
 *  scan loop). */
private class PairingGate {
    private val expiryMs = MutableStateFlow(0L)
    // The host suspended (and resumed) while this window was open; cleared by the next open().
    private val slept = AtomicBoolean(false)
    private val opened = java.util.concurrent.atomic.AtomicLong(0)
    val scanFailures = ScanFailures()
    fun open() {
        slept.set(false)
        scanFailures.windowOpened()
        opened.incrementAndGet()
        expiryMs.value = System.currentTimeMillis() + PAIRING_WINDOW_MS
    }
    fun close() { expiryMs.value = 0L }
    fun isOpen(): Boolean = System.currentTimeMillis() < expiryMs.value
    /** Which window is open (each open() a new one), or 0 when none is: "once per window" keys on it. */
    fun current(): Long = if (isOpen()) opened.get() else 0L
    /** Suspend until a window is open (at once if one is): the discovery loops wait here, not on a timer. */
    suspend fun awaitOpen() { expiryMs.first { System.currentTimeMillis() < it } }
    /** Called on every resume: remembers that this window's discovery was interrupted by a suspend. */
    fun noteResume() { if (isOpen()) slept.set(true) }
    fun sleptDuringWindow(): Boolean = slept.get()
}

// Reconnection is delegated to BlueZ's kernel background auto-connect (a bonded watch is marked
// Trusted and a single standing Device1.Connect() intent is left in place — BlueZ reconnects it the
// instant it advertises). There is therefore no reconnect poll to stall, and no process-restart
// watchdog: a process restart can't fix a wedged bluetoothd anyway (we're a --user service; the only
// real remedy is `systemctl restart bluetooth` or an adapter reset), and the empirical record showed
// such restarts looping uselessly against an out-of-range watch. Genuine crashes are still caught by
// systemd Restart=on-failure; a bond the watch no longer honours is handled by the broken-bond
// detector (startChurnDetector) — see its KDoc for why a connect-failure count never deletes a bond.

// How often to check whether an external process's Bluetooth discovery is blocking reconnection.
private val DISCOVERY_WARN_INTERVAL = 60.seconds
// A watch that merely drifts out of range reconnects within a minute or two via BlueZ's kernel
// accept-list passive scan — which is invisible to D-Bus and never sets Adapter1.Discovering, so it
// is NOT what this monitor detects. Only a genuinely stuck reconnect — an external client holding an
// ACTIVE discovery session that monopolises the single controller scanner — keeps the watch down
// indefinitely. Require the (bonded watch disconnected + external discovery active) condition to
// persist this long before alarming, so a benign out-of-range drop that merely coincides with a
// brief external scan never fires a false "blocked by a Bluetooth scan" notification.
private val DISCOVERY_WARN_GRACE = 5.minutes

// Broken-bond / one-sided-bond churn: after the watch is unpaired ON THE WATCH, the host still holds
// the bond (and Trusted), so BlueZ reconnects then immediately tears the link down with an
// authentication failure (the watch no longer honours the bond), every few seconds. BlueZ surfaces
// each as `org.bluez.Device1.Disconnected(reason=org.bluez.Reason.Authentication)` — distinct from an
// out-of-range drop, which carries `org.bluez.Reason.Timeout`. Count those auth-failure disconnects
// and, past a threshold, notify with a one-tap re-pair action. This is proximity-independent: a far
// (out-of-range) watch only ever produces Reason.Timeout, so it is never flagged. Requires BlueZ
// >= 5.83 (when the Device1.Disconnected signal landed); on older BlueZ no signal arrives and the
// detector simply never fires — safe, just no auto-detection.
private val BROKEN_BOND_WINDOW = 3.minutes
private const val BROKEN_BOND_FLAPS = 5   // auth-failure (Reason.Authentication) disconnects → notify
private val RENOTIFY_INTERVAL = 10.minutes // re-show the churn notification this often while it persists

// After a firmware/language op is last seen active, it still counts as running for this long: a flash
// reboots the watch (a disconnect that can outlast a minute), and the same watch must reconnect to confirm
// the update, so neither a manual disconnect nor a switch to another watch may take the link meanwhile.
private val WATCH_OP_GRACE = 2.minutes
/** The longest [PebbleIntegration] keeps the phone awake for one firmware or language transfer. */
private val TRANSFER_AWAKE_MAX = 30.minutes
                                           // (in place, via replaces_id — it updates, never stacks)
// The OTHER broken-bond direction: the host lost the BlueZ pairing (e.g. `bluetoothctl remove`) while
// libpebble still wants the watch. It can never reconnect without a fresh pair, so once it's been
// unbonded this long (fires on the 2nd consecutive poll), we forget it + notify. Short, but long enough
// to outlast a `systemctl restart bluetooth` (BlueZ reloads bonds from disk in a few seconds).
private val HOST_BOND_LOST_GRACE = 10.seconds

// Sleep guard (power/SleepGuard): after WatchNotifier queues a notification, libpebble3's BlobDB picks
// the new row up through a Room flow a moment later; until then it isn't visible in WatchLinkActivity,
// so a notification queued this recently still counts as pending for a suspend.
private const val NOTIFICATION_PICKUP_GRACE_MS = 1_000L
// On-connect health request: skipped when the last one is this recent (a reconnect after a short drop;
// on a live link the watch's own 15-minute datalog flushes keep the data coming anyway).
private val HEALTH_RECONNECT_MIN_AGE = 15.minutes

private val log = KotlinLogging.logger {}

class PebbleIntegration(
    private val notificationFlow: Flow<NotificationEvent>,
    private val scope: CoroutineScope,
    private val serviceConn: DBusConnection,
) {
    private lateinit var libPebble: StoandlLibPebble
    private lateinit var healthSettingsDao: HealthSettingsEntryRealDao
    private lateinit var watchConnector: WatchConnector
    private lateinit var firmwareControl: FirmwareControl
    private lateinit var languageControl: LanguageControl
    private lateinit var screenshotControl: ScreenshotControl
    private lateinit var logsControl: LogsControl
    /** Sideload, screenshot, watch logs and core dump: started over D-Bus, followed via TaskStatus/TaskChanged. */
    private val watchTasks = WatchTasks(scope) { kind, status ->
        emit(StoandlControl.TaskChanged(STOANDL_OBJECT_PATH, kind.token, status))
    }
    private lateinit var debugControl: DebugControl
    private lateinit var developerControl: DeveloperControl
    /** The app store (store.*): search, pictures, installs as the sideload task, the update check. */
    private lateinit var storeService: StoreService
    // Null when notification.per_app is off (no store to manage).
    private var notificationAppsControl: NotificationAppsControl? = null
    private val libPebbleRef = AtomicReference<LibPebble?>(null)
    private val weatherSyncRef = AtomicReference<WeatherSync?>(null)
    // The places weather sync forecasts for, across its restarts (each WeatherSync publishes here, and clears it
    // when stopped): the Preferences plugin's weather locations.
    private val forecastPlaces = MutableStateFlow<List<WeatherPlace>>(emptyList())
    // The one GeoClue provider (weather's current location and watchapps' geolocation share its client
    // and cache), rebuilt when weather.gps_desktop_id changes; only this holder ever stops it.
    private val geoClue = GeoClueProviders({ config.weatherGpsDesktopId }) { id -> GeoClueLocationProvider(id, wakeups()) }
    private val healthExporterRef = AtomicReference<HealthExporter?>(null)
    // Battery insights (see docs). Heartbeat is the primary source and is fed straight from the
    // WebServices stoandl hands libpebble3, so its ref is a plain field (initialised before init() builds it);
    // the GATT-level series is a fallback started/stopped by applyBattery. Both null when disabled.
    private val batteryStoreRef = AtomicReference<BatteryStore?>(null)
    private val heartbeatStoreRef = AtomicReference<HeartbeatStore?>(null)
    private val batteryFullAlert = BatteryFullAlert(::announceBatteryFull)
    private val watchPrefsControlRef = AtomicReference<WatchPrefsControl?>(null)
    private val calendarSyncRef = AtomicReference<LinuxSystemCalendar?>(null)
    // Held for the daemon lifetime so its host-DND backend (bus connection / gsettings monitor) and
    // sync coroutines aren't dropped; null when dnd.sync=off or no host backend was detected.
    private var dndSync: DndSync? = null
    // KClock's alarms and timers on the watch (alarms.*).
    private lateinit var kclock: KClockMonitor
    // The desktop light/dark follower; null when appearance.follow_desktop is off.
    private var appearanceSync: AppearanceSync? = null
    // The extension supervisor (companion apps). Constructed in init() before the control service so
    // the `stoandl ext` D-Bus methods can drive it; started after libPebble is up.
    private lateinit var extensionManager: ExtensionManager
    // Live config: a holder reloaded on every SetConfig/SetSyncEnabled write. `config` is a getter over
    // it, so existing `config.x` reads (and the new apply*/reconcile paths) see the current value rather
    // than a frozen startup snapshot — that's what makes settings apply without a restart.
    private val configStore = ConfigStore()
    private val config: StoandlConfig get() = configStore.current()
    // The config [reloadConfig] last applied: what it diffs a reload against. Not configStore.current(),
    // which other readers of the file (CalendarSources' read-modify-write) also publish to, so a hand edit
    // they picked up first would otherwise never be applied.
    private var appliedConfig: StoandlConfig = configStore.current()
    /** Pictures attached to notifications: stored when sent, served when the watch pulls them. */
    private val notificationImages = NotificationImageStore(File(CacheDirs.root(), "images/notifications"))
    // Global allow/block notification filters (own file under configDir; live-mutable via D-Bus).
    private val notificationFilters = NotificationFilters(File(StoandlConfig.configDir(), "notification-filters"))
    // Per-app overrides of notification.app_name (own file under configDir; set live via NotifSetAppName).
    private val appNamePlacements = AppNamePlacements(File(StoandlConfig.configDir(), "notification-app-name"))
    // "Mute all for a while", apart from the per-app mutes (own file under configDir; set via NotifSetMuteAll).
    private val globalMute = GlobalMute(
        File(StoandlConfig.configDir(), "notification-muted-until"),
        onChanged = { emit(StoandlControl.NotifMuteAllChanged(STOANDL_OBJECT_PATH)) },
    )
    // Single chats muted from the wrist (own file under configDir; lifted via UnmuteChat).
    private val chatMutes = ChatMutes(File(StoandlConfig.configDir(), "notification-chat-mutes.json"))
    // Secret store for CalDAV passwords: the system keyring (org.freedesktop.secrets) when it's unlocked,
    // else a 0600 file under the config dir (kept OUT of backups). So a password never sits in
    // stoandl.conf or a backup tarball. Used by the live calendar sources + the source-CRUD methods.
    private val secretStore: SecretStore =
        LayeredSecretStore(SecretServiceStore(), FileSecretStore(File(StoandlConfig.configDir(), "secrets")))
    /** The speech models and voices, shared by speech to text and text to speech. */
    private val voiceModels = VoiceModels(scope)
    /** Speech to text (`voice.*`): the watch's dictation, D-Bus Transcribe and extensions' transcribe. */
    private val voiceBackends = VoiceBackends(configStore, secretStore, voiceModels)
    /** Text to speech (`tts.*`): extensions' synthesize for the watch speaker, D-Bus Speak on this device. The
     *  sleep guard is built later; a synthesis or a reading keeps the system awake once it is. */
    private val ttsService = TtsService(TtsBackends(configStore, secretStore, voiceModels, ResidentPiper(scope)), scope,
        keepAwake = { why -> sleepGuard?.holdAwake(why) ?: AutoCloseable {} })
    private val voiceControl = VoiceControl(voiceBackends, configStore) { model ->
        // A model downloaded from the GUI/CLI becomes the one in use. Speech to text comes on with it unless
        // another backend (a custom command, HTTP) is set; text to speech only when it was off.
        val c = configStore.current()
        when (model.kind) {
            ModelKind.STT -> if (c.voiceBackend == StoandlConfig.VoiceBackend.OFF || c.voiceBackend == StoandlConfig.VoiceBackend.LOCAL) {
                persistConfig("voice.local_model", model.id)
                persistConfig("voice.backend", "local")
                log.info { "Voice: using ${model.name}" }
            }
            ModelKind.TTS -> {
                persistConfig("tts.local_voice", model.id)
                if (c.ttsBackend == StoandlConfig.VoiceBackend.OFF) persistConfig("tts.backend", "local")
                log.info { "Text to speech: voice ${model.name}" }
            }
        }
    }
    // libpebble3's internal services (its DAOs, the plugin registry's instances, …), set in init().
    private lateinit var jvm: JvmLibPebble
    /** The Send Text app's D-Bus surface, with `chat.enabled` as libpebble3 was built with it. */
    private lateinit var chatControl: ChatControl
    private fun jvmOrNull(): JvmLibPebble? = if (::jvm.isInitialized) jvm else null
    private val pluginControl = PluginControl(
        libPebble = { libPebbleRef.get() },
        plugins = { jvmOrNull()?.plugins().orEmpty() },
        permissionDao = { jvmOrNull()?.appPermissions },
        appNames = { libPebbleRef.get()?.let { lp -> allApps(lp).associate { it.properties.id to it.properties.title } }.orEmpty() },
        enabled = { configStore.current().pluginsEnabled },
    )
    // One HTTP client for the network calendar sources (iCal feeds + CalDAV), built lazily the first
    // time a network source exists and reused across live source rebuilds.
    private val calendarHttpClient by lazy { stoandlHttpClient() }
    /** Each calendar source's last problem and last good read, for ListCalendarSources. */
    private val calendarHealth = SourceHealth()
    /** Saves to-dos to `calendar.todos`; what it couldn't send is retried on every calendar sync (one kept
     *  back by a sync of its file, also once that sync is over). */
    private val todoWriter by lazy {
        TodoWriter(
            target = { configStore.current().calendarTodos },
            accounts = { configStore.current().calendarCalDav },
            accountIdFor = { calendarSyncRef.get()?.accountIdFor(it) },
            secretStore = secretStore,
            client = calendarHttpClient,
            queueDir = File(StoandlConfig.configDir(), "todo-queue"),
            scope = scope,
        )
    }
    // The single MPRIS music bridge (built once by libpebble3 through JvmHost.music; gated live on
    // music.enabled). Set when libpebble3 first asks for it.
    private var mprisMusicControl: MprisMusicControl? = null
    // The shared notification send choke point (assigned in init()); passed to StoandlControlImpl so
    // SendTestNotification can inject through the same path desktop/extension notifications use.
    private lateinit var watchNotifier: WatchNotifier
    // The user's named vibes (libpebble3's VibePatternDao), shared by the send path, setStyle and NotifSetVibePattern.
    private lateinit var vibePatterns: VibePatterns
    // The health on-connect-request collector (when health.sync is on), held so applyHealth can cancel it.
    private var healthRequestJob: Job? = null
    // Last successful sync time (epoch seconds) per discrete-sync service (weather/calendar/health), for
    // GetSyncStatus's lastSync column; continuous services (notif/music/dnd) report live/mode instead.
    private val lastSyncAt = ConcurrentHashMap<String, Long>()
    private fun stampSync(service: String) { lastSyncAt[service] = System.currentTimeMillis() / 1000 }
    private val contactResolver = ContactResolver { config.vcardPaths }
    // This device's Do Not Disturb, for the notifications marked silent and the calls kept from ringing
    // (dnd.sync's mirror has a backend of its own).
    private val hostDnd = HostDndReader(scope)
    private val dialerNameCache = DialerNameCache()
    private val missedCallLog = MissedCallLog()
    // Which of the modem's, NeoChat's and the test calls the watch shows. Null until libPebble is built.
    private val callArbiter = AtomicReference<CallArbiter?>(null)
    // Headless BlueZ pairing agent so MITM/Secure-Connections pairing (newer Pebble firmware,
    // e.g. Time 2) can complete without a desktop UI — the user just confirms the code on the watch.
    private val pairingAgent = BluezPairingAgent()
    private val pairingGate = PairingGate()
    // "pending:" while pairing is in progress; "confirm:<code>" while awaiting the user's numeric-
    // comparison decision; "ok:…" / "error:…" / "timeout:…" when done.
    private val pairingState = AtomicReference<String>("")
    // Numeric-comparison confirmation: the BlueZ agent parks here until ConfirmPairing answers.
    private val pairingConfirmation = PairingConfirmation()
    // True only for a client-initiated (Pair/Repair) window: require an explicit ConfirmPairing before
    // bonding. The notification re-pair path leaves it false (auto-accept — the user already consented).
    // Shared (mutable) with StoandlControlImpl, which flips it around the monitored window.
    private val requireConfirm = AtomicBoolean(false)
    // The in-flight monitored pairing's result, so a decline/timeout resolves PairStatus immediately.
    // Also marks which monitor owns the window: only that one may end it (see openPairingWindowAndMonitor).
    private val pairingResult = AtomicReference<CompletableDeferred<String>?>(null)
    // Bond-state cache keyed by identifier.asString — avoids repeated BlueZ D-Bus round-trips.
    private val bondCache = ConcurrentHashMap<String, Boolean>()
    // Long-lived session-bus connection for notifications that carry an action button, plus a map of
    // notification id → callback to run when the user taps it (org.freedesktop.Notifications.ActionInvoked).
    @Volatile private var notifConn: DBusConnection? = null
    private val notificationActions = ConcurrentHashMap<UInt32, (String) -> Unit>()
    // Suspend awareness — logind delay lock around watch deliveries + the resume signal the wall-clock
    // schedulers ride on; see [SleepGuard]. Built in init() right after libpebble3's graph (before the
    // syncers that take its resume signal), started once libPebble is up.
    private var sleepGuard: SleepGuard? = null
    private var routeStore: NotifRouteStore? = null
    // Built before the sleep guard (libpebble3's graph needs it first); it reaches the guard when a session starts.
    private val voiceProvider by lazy {
        StoandlTranscriptionProvider(voiceBackends, configStore, scope) { why -> sleepGuard?.holdAwake(why) ?: AutoCloseable {} }
    }
    // power.quiet_time_link_off: no watch link during the watch's scheduled Quiet Time; started before
    // libpebble3 connects anything, so a restart inside the window stays paused.
    private var quietTimeLink: QuietTimeLink? = null
    /** The display's on/off state, sampled only while the datalog pause or the Quiet Time link pause follows it. */
    private val displayState = DisplayState(scope)
    // `stoandl watch disconnect|connect`; restored before libpebble3 connects anything.
    private lateinit var manualDisconnect: ManualDisconnect
    private lateinit var linkActivity: WatchLinkActivity
    @Volatile private var lastHealthRequestMs = 0L
    // Datalog send state last pushed to the connected watch (null = none yet); see startDatalogPolicy.
    @Volatile private var datalogSendState: Boolean? = null
    // When the datalog pause started, to ask for the backlog at the end of a long one.
    private val datalogPause = DatalogPause()

    fun init() {
        // Register the pairing agent before any connection so MITM pairing has an answerer. It is the
        // system's default agent, so it answers for every device: it lets only a Pebble bond, and only
        // while a pairing window is open (mayPair), and authorises services only for Pebbles.
        //  - onConfirm: numeric-comparison decision (see onPairingConfirm) — block for the user on a
        //    client-initiated window, accept on a notification's window.
        //  - mayPair: Just Works (RequestAuthorization) and legacy PIN pairing.
        //  - onPairingCode: display-only passkey path — just surface the code.
        pairingAgent.register(
            onPairingCode = { code ->
                if (pairingGate.isOpen()) pairingState.set("pending:Confirm code $code on the watch")
            },
            onConfirm = ::onPairingConfirm,
            mayPair = { device -> mayPair(device, "pairing") },
            mayUseService = { device, uuid ->
                (pebbleAt(device) != null).also { ok ->
                    if (!ok) log.info { "Refusing service $uuid for $device — not a Pebble stoandl knows" }
                }
            },
        )

        // PKJS weather for classic watchfaces (Yahoo YQL, OWM 2.5), handed to libpebble3 once;
        // weather.intercept_pkjs is read per request.
        val pkjsWeatherHttp = stoandlHttpClient()
        val openMeteoNow = OpenMeteoNow(pkjsWeatherHttp)
        val pkjsPlaces = PkjsPlaces(
            knownLocations = { configStore.current().weatherLocations },
            reverseGeocodeEnabled = { configStore.current().weatherReverseGeocode },
            reverseGeocode = NominatimReverseGeocoder(pkjsWeatherHttp)::nameAt,
            search = openMeteoNow,
        )
        val interceptPkjs = { configStore.current().weatherInterceptPkjs }

        // The single notification choke point + its action router (Phase 0 of the extension system):
        // both the desktop bridge and every extension push through `watchNotifier`, and every watch-side
        // action routes back through `watchActionRouter` via the shared `routeTable`. The desktop owner
        // holds the watch-item → D-Bus-id map so a wrist dismiss can CloseNotification the original.
        // In-memory route table, bounded by age and count. The watch offers actions from its history too
        // (watchClaims advertises SupportsTwoWayDismissal), so routes outlive the popup.
        val routeTable = NotifRouteTable()
        val desktopOwner = DesktopNotifOwner(
            routeTable,
            syncDismissals = { configStore.current().notificationSyncDismissals },
            // watchNotifier needs libpebble3's DAOs, so it is built once the graph is; a desktop close only
            // reaches this after libPebble.init().
            retract = { watchNotifier.retract(it) },
        )
        // Routes survive a daemon restart: wrist actions from the watch's history keep working.
        routeStore = NotifRouteStore(File(CacheDirs.root(), "notification-routes.json"), routeTable, scope, desktopOwner::routeEpoch)
        desktopOwner.resumeRoutes(routeStore?.load())
        val notifOwners = NotifOwnerRegistry().apply { register(desktopOwner) }
        // Watch-side notification actions and wrist replies: libpebble3's graph takes them as it is built,
        // the router behind them needs the graph's DAOs (attached below, before anything connects).
        val wristActions = LateNotificationActions()

        // The Linux calendar reader — always built (reads its sources live from config), so a source
        // added later via the GUI/CLI syncs with no restart. libpebble3's PhoneCalendarSyncer reads it
        // and handles all pin creation/diffing/deletion itself.
        val calendarSync = buildCalendarSync()
        calendarSyncRef.set(calendarSync)
        // The phone's battery and radios for the built-in Phone plugin (UPower, NetworkManager, ModemManager).
        val phoneState by lazy { PhoneState(::wakeups) }

        // libpebble3, built from everything stoandl supplies (JvmHost). Its config is a projection of
        // stoandl.conf (forward PPoG, lanDevConnection, the catch-up window, the calendar and plugin knobs; see
        // libPebbleConfigOf), written over whatever an earlier run persisted before the graph is built;
        // [reconcile] re-projects it after every config change (libPebble.updateConfig). Each service below
        // is built when libpebble3 first asks for it.
        // chat.enabled is restart-scoped: the capability, the JvmHost claim and the platform read it once, here.
        val chatEnabled = config.chatEnabled
        val jvm = createJvmLibPebble(JvmHost(
            config = libPebbleConfigOf(configStore.current()),
            webServices = StoandlWebServices(heartbeatStoreRef, batteryFullAlert::onHeartbeat),
            tokenProvider = NoOpTokenProvider,
            proxyTokenProvider = MutableStateFlow(null),
            transcription = voiceProvider,
            pkjsInterceptors = InjectedPKJSHttpInterceptors(listOf(
                OpenWeather25Interceptor(interceptPkjs, openMeteoNow, pkjsPlaces, ktorPassThrough(pkjsWeatherHttp)),
                YahooWeatherInterceptor(interceptPkjs, openMeteoNow, pkjsPlaces),
            )),
            // Plugins' Pebble.oauth with the user's own OAuth apps (<configDir>/oauth/<slug>.conf).
            pluginOAuth = LocalPluginOAuth(File(StoandlConfig.configDir(), "oauth"), secretStore) { title, url ->
                try { ProcessBuilder("xdg-open", url).start() } catch (e: Exception) { log.info { "Can't open a browser: ${e.message}" } }
                sendDesktopPrompt(title, "Sign in in your browser: $url", emptyList()) {}
            },
            // What the phone claims to the watch in the PhoneAppVersion handshake: capability bits and OS
            // type (Android: on OSType.Unknown the firmware never engages its music endpoint, confirmed by
            // a btmon capture against the Android app).
            capabilities = PhoneCapabilities(WatchClaims.phoneCapabilities(chatEnabled)),
            platformFlags = PlatformFlags(WatchClaims.platformFlags),
            // Sync the per-app list + mute states to the watch (Notifications settings menu + wrist
            // write-back); off keeps notificationAppRealDao out of the BlobDB sync set. BLE-only.
            syncNotificationApps = config.notificationSyncToWatch,
            // chat.enabled: the watch's Send Text app (its locker row and libpebble3's replies record). Restart-scoped,
            // like the SupportsSendTextApp bit claimed with it above.
            chatSupported = chatEnabled,
            notificationSource = {
                DbusNotificationListenerConnection(
                    notificationFlow, scope,
                    // Read live so editing call.dialer_apps takes effect on the next notification.
                    dialerApps = { config.dialerApps },
                    dialerNameCache = dialerNameCache,
                    watchNotifier = { this.watchNotifier },
                    desktopOwner = desktopOwner,
                    openActionOn = { configStore.current().notificationOpenAction },
                    callShown = { callArbiter.get()?.shown ?: flowOf(null) },
                    voiceNotes = VoiceNotes(voiceBackends, configStore),
                    keepAwake = { why -> sleepGuard?.holdAwake(why) ?: AutoCloseable {} },
                    clockRings = { kind -> kclock.rings(kind) },
                )
            },
            // Route every watch-side notification action to whoever sent it (desktop bridge or an
            // extension) via the shared routeTable: Dismiss marks the item read + closes the originating
            // desktop notification over D-Bus / fires the extension's onDismiss; the "Mute" action mutes
            // host-side; Reply/named actions reach the owner.
            notificationActions = { wristActions },
            // A systemd-timedated watcher, so a host timezone change while the watch stays connected
            // re-pushes the clock (SetUTC); otherwise the watch only learns the time at connect.
            timeChanged = { TimedateTimeChanged() },
            // The MPRIS bridge: the watch's Music app shows now-playing and its buttons drive the desktop
            // player. Built once and gated live on music.enabled — it reads the config store per event, so
            // turning music control on/off (and switching the volume target) takes effect without a restart.
            // libpebble3's Music plugin (now playing, play/pause, skip) sits on the same object.
            music = { MprisMusicControl(scope, configStore).also { mprisMusicControl = it } },
            // PhoneCalendarSyncer turns desktop calendar events into watch timeline pins. The reader gates
            // on calendar.enabled live (no events while off → pins removed; refresh on re-enable) and
            // exposes nothing until a source is configured.
            calendar = { calendarSync },
            // Backs MissedCallSyncer with our own log so missed calls become timeline pins.
            callLog = { missedCallLog },
            // Which calls ring through Do Not Disturb (call.dnd_allow), asked only while the watch respects it.
            callFilter = {
                DndCallFilter(hostDnd::isOn, { configStore.current().callDndAllow }, contactResolver, scope,
                    appCaller = { number -> callArbiter.get()?.appCaller(number) })
            },
            // Serve notification pictures from our store (the watch pulls them over the imaging endpoint).
            notificationImages = { notificationImages },
            // GeoClue2 for watchapps' navigator.geolocation (PKJS) and location-aware sports/GPS apps. The
            // GeoClue provider is only created when a watchapp first asks, and it is weather's (one client
            // at a time, one fix cache). Off (the default), the watchapp's error says it's disabled (opt-in).
            geolocation = { LiveGeolocation(enabled = { config.geolocation }, provider = geoClue::current) },
            phoneBattery = { PhoneBatteryMonitor(phoneState.batteryLevel) },
            phoneNetwork = { PhoneNetworkMonitor(phoneState.cellGeneration, phoneState.connection) },
            // The Send Text app's SMS through ModemManager, ready while a modem that can send is enabled.
            chat = { if (chatEnabled) ModemChatPlatform(scope).also { it.start() } else UnsupportedChatPlatform },
            // A watchapp's audio stream to its companion JS, on the libspeex dictation decodes with.
            audioDecoder = { LibspeexFrameDecoder },
            // Find my phone (libpebble3's FindMyPhone plugin): the freedesktop alarm sound, with a Stop button.
            phoneSound = {
                FindMyPhoneRinger(notify = { onStop ->
                    val id = sendDesktopPrompt("Find my phone", "Your watch is ringing this phone.", listOf("stop" to "Stop")) { onStop() }
                    AutoCloseable { closeDesktopNotification(id) }
                })
            },
            // Plugins' secure storage on our secret store (keyring, else the 0600 secrets file).
            pluginSecrets = PluginSecretStore(secretStore)::forPlugin,
        ))
        this.jvm = jvm
        chatControl = ChatControl(libPebbleRef::get, chatEnabled)
        linkActivity = jvm.linkActivity
        sleepGuard = SleepGuard(
            scope = scope,
            linkActivity = linkActivity,
            holdLock = config.powerSleepGuard,
            maxHold = config.powerSleepGuardMaxMs.milliseconds,
            pendingWork = ::pendingWatchWork,
            beforeSleep = ::beforeSleep,
        )

        // Always built now — `notification.per_app` is toggled live (consulted per-push in WatchNotifier),
        // so the store must always exist; it's just not consulted while per_app is off.
        val notifDao = jvm.notificationApps
        val timelineNotifDao = jvm.timelineNotifications
        vibePatterns = VibePatterns(jvm.vibePatterns)
        configEnvironment = configEnvironment.copy(
            customVibeNames = { runBlocking { vibePatterns.custom().keys.toList() } },
            todoLists = ::todoListOptions,
        )
        watchNotifier = WatchNotifier(
            libPebbleRef, routeTable, notifDao, timelineNotifDao, configStore, notificationFilters, appNamePlacements,
            notificationImages, vibePatterns::custom, deviceInUse = SessionLock::inUse,
            mutedUntil = { globalMute.mutedUntil() },
            hostSilenced = { hostDnd.isOn() },
            bannerTitle = { bannerTitleFor(libPebble.watchesIfLoaded()) },
            chatMutes = chatMutes,
        )
        wristActions.attach(WatchActionRouter(routeTable, notifOwners, notifDao, timelineNotifDao, scope, notificationImages, chatMutes = chatMutes))
        // Extension supervisor: constructed now (so the control service can reach it); started below.
        extensionManager = ExtensionManager(
            extDir = File(StoandlConfig.configDir(), "ext"),
            confFile = StoandlConfig.configFile(),
            enabledAtStart = config.extensionsEnabled,
            extConfig = config.extensionConfig,
            watchNotifier = watchNotifier,
            owners = notifOwners,
            libPebbleRef = libPebbleRef,
            scope = scope,
            alertsAllowed = { alertsAllow { c -> c.alertsExtensions } },
            // The quarantine alert's Restart button, through the one desktop-action path.
            alertWithAction = { summary, body, label, onAction ->
                sendDesktopPrompt(summary, body, listOf("restart" to label)) { onAction() }
            },
            notificationImagesOn = { configStore.current().notificationImages },
            transcribe = { path, language -> voiceControl.transcribe(path, language) },
            synthesize = ttsService::synthesize,
            prepareSynthesize = ttsService::prepare,
            addTodo = ::addTodo,
            pluginAccess = pluginControl,
            pluginHost = object : ExtensionPluginHost {
                override fun register(plugin: NativePlugin) {
                    libPebble.registerPlugin(plugin)
                    emit(StoandlControl.PluginsChanged(STOANDL_OBJECT_PATH))
                }
                override fun unregister(pluginUuid: kotlin.uuid.Uuid) {
                    libPebble.unregisterPlugin(pluginUuid)
                    emit(StoandlControl.PluginsChanged(STOANDL_OBJECT_PATH))
                }
            },
            secrets = secretStore,
            holdAwake = { why -> sleepGuard?.holdAwake(why) ?: AutoCloseable {} },
        )

        libPebble = StoandlLibPebble(jvm.libPebble)
        libPebbleRef.set(libPebble)
        kclock = KClockMonitor(
            scope, routeTable,
            push = { req, owner, token -> watchNotifier.push(req, owner, token) },
            retract = { watchNotifier.retract(it) },
            pin = AlarmPin(libPebble::insertOrReplace, libPebble::delete),
            holdAwake = { why -> sleepGuard?.holdAwake(why) ?: AutoCloseable {} },
            wakeups = ::wakeups,
        ).also(notifOwners::register)
        callArbiter.set(CallArbiter(libPebble.currentCall, onWatch = jvm.callScreen::has))
        healthSettingsDao = jvm.healthSettings
        firmwareControl = FirmwareControl(libPebbleRef, scope, { config }, pendingInstalls = jvm.pendingFirmwareInstalls, notifyDesktop = { summary, body, action ->
            // Desktop-only (not bridged to the watch): the watch gets a direct notif too.
            if (action == null) sendDesktopNotification(summary, body, STOANDL_DESKTOP_ONLY_APP)
            else sendActionableNotification(summary, body, action.first, onInvoke = action.second)
        })
        languageControl = LanguageControl(libPebbleRef, scope, { config })
        screenshotControl = ScreenshotControl(libPebbleRef)
        logsControl = LogsControl(libPebbleRef)
        debugControl = DebugControl(libPebbleRef)
        developerControl = DeveloperControl { libPebbleRef.connectedDevice<ConnectedPebbleDevice>() }
        storeService = buildStoreService(jvm)
        // Always built (the per-app store always exists now); per_app only gates enforcement in push().
        notificationAppsControl = NotificationAppsControl(jvm.notificationApps, appNamePlacements, vibePatterns::custom)
        watchConnector = jvm.watchConnector
        manualDisconnect = ManualDisconnect(
            connector = watchConnector,
            marker = File(StoandlConfig.configDir(), "watch-disconnected"),
            persist = { config.connectionDisconnectPersists },
        ).also { it.restore() }
        quietTimeLink = QuietTimeLink(
            scope = scope,
            libPebble = libPebble,
            watchConnector = watchConnector,
            enabled = configStore.updates.map { it.powerQuietTimeLinkOff }
                .stateIn(scope, SharingStarted.Eagerly, config.powerQuietTimeLinkOff),
            display = displayState.on,
            mustStayOn = ::linkNeeded,
            pendingWork = ::quietTimeOwed,
            wakeups = wakeups(),
            firmware = ::lastKnownFirmware,
        ).also { it.start() }
        libPebble.init()
        // From here every stoandl reader shares one StateFlow of the watches, holding the known watches from
        // its first value on (libpebble3 emits nothing until it loaded them).
        libPebble.loadWatches(scope, warnAfter = KNOWN_WATCHES_WARN, giveUpAfter = KNOWN_WATCHES_GIVE_UP)
        // Built-in plugins that need LibPebble itself (libpebble3's graph builds LibPebble from the plugin
        // registry). They serve only while plugins.enabled is on (the registry gates lookups).
        libPebble.registerPlugin(WeatherPlugin(libPebble, ::lastKnownFirmware))
        libPebble.registerPlugin(PreferencesPlugin(
            libPebble, ::lastKnownFirmware,
            complications = configStore.updates.map { it.pluginsComplications },
            places = forecastPlaces,
        ))
        // stoandl.conf's plugins.preferred over what libpebble3 kept in its Java Preferences.
        applyPreferredSources()
        // Plugin subscriptions re-poll on the coroutine clock, which stops during suspend: re-read on resume.
        scope.launch {
            wakeups().collect {
                jvm.plugins().forEach { p ->
                    when (p) {
                        is io.rebble.libpebblecommon.plugin.JsPlugin -> p.refreshAllSources()
                        is de.yoxcu.stoandl.ext.ExtensionPlugin -> p.refreshAllSources()
                    }
                }
            }
        }
        // Permission requests (plugins on) are asked on the watch and the desktop (alerts.permissions).
        PermissionPrompter(
            scope = scope,
            libPebble = libPebble,
            permissionRows = jvm.appPermissions.allFlow(),
            appName = { uuid -> allApps(libPebble).firstOrNull { it.properties.id == uuid }?.properties?.title },
            allowed = { alertsAllow { c -> c.alertsPermissions } },
            appNamePlacement = { config.notificationAppName },
            desktopPrompt = { summary, body, actions, onAction -> sendDesktopPrompt(summary, body, actions, onAction = onAction) },
            closeDesktop = ::closeDesktopNotification,
            waitUntil = { deadlineMs -> delayUntilWallClock(deadlineMs, wakeups()) },
        ).start()
        sleepGuard?.start()
        startTransferKeepAwake()
        startUserFacingErrors()
        startScanLoop()
        startAutoConnect()
        trackWatchOps()
        startClassicWatch()
        startDiscoveryInterferenceWarning()
        startNotificationActionListener()
        startChurnDetector()
        registerControlService()
        startSignalEmitters()
        startCallMonitors()
        applyWeather()
        startWatchPrefsSync()
        startConfigReload()
        startDatalogPolicy()
        startWakeOnWatch()
        applyDnd()
        applyAppearance()
        applyAlarms()
        // User extensions (companion apps): host-side child processes that drive watch notifications
        // (and reply/actions / watchapp AppMessages) over stdio JSON-RPC. They push through the same
        // watchNotifier choke point as desktop notifications, so per-app mute/style applies to them too.
        // (Constructed above; started here, after libPebble is up.) Managed live via `stoandl ext`.
        extensionManager.start()
        // A downgrade the watch can't boot directly goes through recovery (PRF); libpebble3 finishes it there
        // on its own (PendingFirmwareInstalls), so there is nothing to resume here.
        startFirmwareNotifier()
        startLanguageAutoUpdate()
        startStoreUpdateCheck()
        startDeveloperAutostart()
        // Persist custom-watchapp datalog frames (PebbleKit DataLogging) to NDJSON. libpebble3 emits
        // them on Datalogging.thirdPartyEvents; without a subscriber they're simply dropped (as before).
        if (config.datalog) {
            DatalogStore(jvm.datalogging, scope).start()
        } else {
            log.info { "Datalog capture disabled (datalog.enabled=false)" }
        }
        // Health/activity: ask the watch for fresh data on connect (libpebble3 ingests it into the
        // shared DB; nothing requests it on its own), and project that DB to readable NDJSON files.
        applyHealth()
        // Battery insights: capture the hourly analytics heartbeat (primary) + a GATT-level fallback.
        applyBattery()
        batteryFullAlert.start(libPebble.watches, scope)
        // The MPRIS SystemMusicControl is handed to libpebble3 above (JvmHost.music) and self-starts when
        // libpebble3 first uses it; nothing to start here, just report the state.
        log.info {
            if (config.musicControl) "Music control enabled (MPRIS → watch Music app; volume: ${config.musicVolume.name.lowercase()})"
            else "Music control disabled (music.enabled=false)"
        }
        log.info {
            if (currentCalendarSources().isNotEmpty())
                "Calendar sync enabled (timeline pins; refresh every ${config.calendarSyncIntervalMinutes}m + on .ics change)"
            else "Calendar sync ready (no source configured yet — add one in the GUI or `stoandl calendar add`)"
        }

        log.info { "libpebble3 initialized" }
        // Last: the public name. Clients wait for it to appear (they aren't D-Bus-activated), so taking it
        // only now means their first calls find Control exported and everything it reports started.
        serviceConn.requestBusName(STOANDL_BUS_NAME)
        log.info { "D-Bus bus name acquired: $STOANDL_BUS_NAME" }
    }

    fun gracefulShutdown() {
        if (!::libPebble.isInitialized) return
        // Stop extension child processes first so they don't orphan when the JVM exits.
        if (::extensionManager.isInitialized) extensionManager.shutdownAll()
        log.info { "graceful BLE shutdown: disconnecting watches" }
        // Release any discovery session we still hold (e.g. an open pairing-window scan) BEFORE we go.
        // BlueZ frees a client's discovery when its D-Bus connection drops on process exit, but the
        // scanner deliberately keeps a process-lifetime connection open, so an in-flight scan that was
        // never cleanly stopped could leave Adapter1.Discovering=true held on that connection until the
        // JVM fully exits — long enough to look like an external scanner is blocking reconnection.
        // Stopping explicitly here is deterministic and closes that window.
        if (libPebble.isScanningBle.value) libPebble.stopBleScan()
        if (libPebble.isScanningClassic.value) libPebble.stopClassicScan()
        runBlocking {
            // Drop the BLE link at the BlueZ level (watch sees us go down → re-advertises), but do NOT
            // use requestDisconnection(): it persists connectGoal=false, which makes the next launch
            // refuse to reconnect to its own watch until a manual re-pair.
            loadedWatches().forEach { device ->
                (device.identifier as? PebbleBleIdentifier)?.let { id ->
                    bluezObjectPath(id.asString)?.let { withContext(Dispatchers.IO) { disconnectBluezDevice(it) } }
                }
            }
            delay(1.5.seconds)
        }
        // Tear down the BlueZ pairing agent registered in init() (no-op if it never registered).
        pairingAgent.unregister()
        // Drop the logind delay lock now rather than when the JVM's pipes close.
        sleepGuard?.stop()
        routeStore?.flush()
        geoClue.stop()
    }

    /**
     * EXPERIMENTAL Bluetooth Classic (BR/EDR) transport. Classic-era Pebbles (Time / Time Steel) use
     * RFCOMM/SPP as their reliable native transport, not BLE. When `classic.discover` is enabled,
     * discover these watches via a BR/EDR inquiry and auto-pair + connect them (see
     * [startClassicDiscovery]) — libpebble3 routes a PebbleBtClassicIdentifier to the
     * BluezBtClassicConnector (a secure RFCOMM socket). The BLE path is untouched — BLE-native watches
     * keep using BLE.
     */
    private fun startClassicWatch() {
        if (!config.classicDiscover) return
        scope.launch {
            // Wait for Bluetooth to be up so the BR/EDR inquiry can reach the watch.
            libPebble.bluetoothEnabled.first { it.enabled() }
            delay(2.seconds)
            log.info { "BT Classic transport on (BR/EDR inquiry only while a pairing window is open)" }
            startClassicDiscovery()
        }
    }

    /** Discover classic Pebbles in a pairing window and hand a new one the goal once (see [PairingWindow]). */
    private fun startClassicDiscovery() {
        // BR/EDR inquiry is ONLY needed to find a NEW watch's MAC — so, like the BLE scan, run it only
        // while a pairing window is open (`stoandl watch pair`). A KNOWN/bonded classic watch needs no scan:
        // it's loaded from the DB and WatchManager reconnects it via the connector paging its fixed MAC
        // (no advertising, no discovery). Inquiry is power/airtime-heavy, so we never leave it running.
        // Like the BLE scan it ignores the display (see startScanLoop), pauses from a PrepareForSleep
        // until the resume (hostSuspending), and steps aside for a connection under way (discoveryDisturbs).
        scope.launch {
            while (true) {
                val btOn = libPebble.bluetoothEnabled.value.enabled()
                val windowOpen = pairingGate.isOpen()
                val disturbs = windowOpen && PairingWindow.discoveryDisturbs(
                    inquiry = true, withContext(Dispatchers.IO) { connectingWatches(libPebble.watchesNow(), readLink = true) },
                )
                if (btOn && PairingWindow.scanAllowed(windowOpen, disturbs, linkActivity.hostSuspending.value)) {
                    if (!libPebble.isScanningClassic.value) {
                        log.info { "BT Classic: discovering (BR/EDR inquiry — pairing window open)" }
                        libPebble.startClassicScan()
                    }
                } else if (libPebble.isScanningClassic.value) {
                    libPebble.stopClassicScan()
                }
                // Outside a window there is nothing to tick for: sleep until the next one opens.
                if (windowOpen) delay(2.seconds) else pairingGate.awaitOpen()
            }
        }
        // For each discovered classic Pebble that is new to stoandl (PairingWindow.classicCandidate): inside
        // a pairing window pair it if needed and give it the goal, once per window; outside one only hint at
        // `stoandl watch pair`, so we never pop an unsolicited pairing prompt on the watch. A known watch is
        // never touched here: WatchManager reconnects the one holding the goal, `watch connect` moves it.
        // Pairing is a blocking ~10s Device1.Pair (confirm the code on the watch) done OUTSIDE the connect
        // attempt so it doesn't race the connection timeout.
        // mac → the window (PairingGate.current(), 0 = none) in which its step was taken: each is decided
        // once per window and once outside, not on every watches emission (scan results included).
        val decidedIn = ConcurrentHashMap<String, Long>()
        val pairingInFlight = ConcurrentHashMap.newKeySet<String>()
        libPebble.watches.onEach { devices ->
            val btOn = libPebble.bluetoothEnabled.value.enabled()
            for (d in devices) {
                val id = d.identifier as? PebbleBtClassicIdentifier ?: continue
                val mac = id.macAddress
                val active = d is ConnectedPebbleDevice || d is ConnectingPebbleDevice
                if (!PairingWindow.classicCandidate(known = d is KnownPebbleDevice, active = active, btOn = btOn)) continue
                val window = pairingGate.current()
                if (decidedIn[mac] == window) continue
                val bonded = classicBondState(id)
                val step = PairingWindow.classicStep(windowOpen = window != 0L, bonded = bonded)
                // Inside a window a bond BlueZ can't read yet is asked again on the next emission; outside one
                // nothing is lost by waiting for the next window (the steps there are a hint or nothing).
                if (bonded != null || window == 0L) decidedIn[mac] = window
                when (step) {
                    PairingWindow.ClassicStep.NONE -> {}
                    PairingWindow.ClassicStep.HINT ->
                        log.info { "BT Classic: discovered unpaired Pebble $mac — run 'stoandl watch pair' (then confirm the code on the watch) to pair it" }
                    PairingWindow.ClassicStep.CONNECT -> {
                        log.info { "BT Classic: connecting $mac (bonded, new to stoandl)" }
                        watchConnector.requestConnection(id)
                    }
                    PairingWindow.ClassicStep.PAIR_THEN_CONNECT -> {
                        if (!pairingInFlight.add(mac)) continue
                        // Report the found watch in `stoandl watch pair`, same as the BLE flow.
                        if (pairingSearching()) {
                            val label = d.displayName().takeIf { it.isNotBlank() } ?: "Pebble"
                            pairingState.set("pending:Found $label — pairing...")
                        }
                        scope.launch {
                            val paired = try {
                                withContext(Dispatchers.IO) { createBondClassic(id) }
                            } finally {
                                pairingInFlight.remove(mac)
                            }
                            if (paired) {
                                log.info { "BT Classic: connecting $mac" }
                                watchConnector.requestConnection(id)
                            } else {
                                log.warn { "BT Classic: pairing $mac failed — try `btmgmt pair -t bredr $mac` by hand" }
                            }
                        }
                    }
                }
            }
        }.flowOn(Dispatchers.IO).launchIn(scope)
    }

    /** The connections under way, for [PairingWindow.discoveryDisturbs]. With [readLink], asks BlueZ
     *  whether a connecting BLE watch's link is up (a PPoG handshake) or it is only arming (away). */
    private fun connectingWatches(devices: List<PebbleDevice>, readLink: Boolean): List<PairingWindow.Connecting> =
        devices.filterIsInstance<ConnectingPebbleDevice>().map { d ->
            val ble = d.identifier as? PebbleBleIdentifier
            PairingWindow.Connecting(
                classic = d.identifier is PebbleBtClassicIdentifier,
                linkUp = d.negotiating || (readLink && ble != null && bluezObjectPath(ble.asString)?.let(::bluezLinkUp) == true),
            )
        }

    private fun startScanLoop() {
        // A suspend inside a pairing window paused its discovery (see beforeSleep): remember it, so the
        // window's PairStatus says why nothing turned up yet (PAIRING_PAUSED_SLEPT).
        wakeups().onEach { pairingGate.noteResume() }.launchIn(scope)
        scope.launch {
            // startBleScan auto-stops after 30s, so we re-issue it while we still want to scan; tick
            // fast so we stop the scan within ~2s of a GATT link coming up (a scan running during the
            // PPoG handshake starves the watch's GATT traffic → the handshake times out and the link is
            // torn down — observed as ~33s connect/drop(reason Local) flapping).
            val tick = 2.seconds
            var displayOffNoted = false // this window's "discovering with the display off" line is logged
            var scannedInWindow = false // a window was open since the scan results were last cleared
            // Once the window is closed (and its scan stopped), drop the scan's results: libpebble3 keeps them
            // until the next scan, and a known watch with one shows as discovered, not known, whenever it lacks
            // the goal, so the auto-connect would take the goal back for it from the watch `watch connect` (or
            // the window's hand-back) gave it to. Watches with the goal or a connection keep their entries.
            fun clearScanResultsAfterWindow() {
                if (!scannedInWindow || pairingGate.isOpen()) return
                scannedInWindow = false
                watchConnector.clearScanResults()
            }
            while (true) {
                // Wait while Bluetooth is off (libpebble3 reads BlueZ: no adapter, powered off or rfkill-blocked).
                val btOn = libPebble.bluetoothEnabled.value.enabled()
                if (!btOn) {
                    if (libPebble.isScanningBle.value) libPebble.stopBleScan()
                    clearScanResultsAfterWindow()
                    if (pairingGate.isOpen()) showPairingScanPause(PAIRING_PAUSED_BT_OFF)
                    libPebble.bluetoothEnabled.first { it.enabled() }
                    clearScanResultsAfterWindow() // the window may have ended while Bluetooth was off
                    showPairingScanPause(null)
                    delay(2.seconds) // brief settle so BlueZ is ready before we scan
                    continue
                }

                // Scan only to discover an *unbonded* watch while a pairing window is open. Stop while a
                // connect is in flight (connecting, even link-less): a scan collides with the connect on
                // BlueZ's single discovery slot (org.bluez.Error.InProgress), and a scan during the PPoG
                // handshake starves the watch's GATT traffic → the handshake times out and the link is
                // torn down. A watch that is already connected doesn't stop it: that's how a second watch
                // is paired. A bonded watch needs no scan — it reconnects via the connector's standing
                // Device1.Connect() (BlueZ's kernel auto-connect).
                val devices = libPebble.watchesNow()
                val connectInFlight = PairingWindow.discoveryDisturbs(inquiry = false, connectingWatches(devices, readLink = false))
                // The display doesn't matter: a pairing window is always an explicit, time-limited
                // request — `watch pair` over ssh with the display off included — and closes on success,
                // decline, timeout or expiry, taking the scan with it. It doesn't keep the host awake,
                // though: beforeSleep() stops the scan on every PrepareForSleep (logind waits for that
                // while the sleep guard holds its delay lock), and hostSuspending keeps this tick from
                // restarting it before the resume. A phone that suspends with the display off therefore
                // only discovers while something keeps it awake; PairStatus says so after such a suspend
                // (PAIRING_PAUSED_SLEPT).
                val windowOpen = pairingGate.isOpen()
                val wantScan = PairingWindow.scanAllowed(windowOpen, connectInFlight, linkActivity.hostSuspending.value)
                if (wantScan && !libPebble.isScanningBle.value) {
                    log.info { "Starting BLE scan" }
                    libPebble.startBleScan()
                } else if (!wantScan && libPebble.isScanningBle.value) {
                    libPebble.stopBleScan()
                }
                if (windowOpen) {
                    scannedInWindow = true
                    showPairingScanPause(devices.firstOrNull { it is ConnectingPebbleDevice }?.let {
                        "$PAIRING_PAUSED_BLE_BUSY${it.displayName()} is connecting (a scan would disturb it)."
                    } ?: pairingGate.scanFailures.note(System.currentTimeMillis())
                        ?: PAIRING_PAUSED_SLEPT.takeIf { pairingGate.sleptDuringWindow() })
                    if (!displayOffNoted && ScreenState.isOn() == false) {
                        displayOffNoted = true
                        log.info {
                            "Pairing window open with the display off — discovering anyway: it's an explicit, " +
                                "time-limited pairing request"
                        }
                    }
                    delay(tick)
                } else {
                    // The scan was stopped above.
                    clearScanResultsAfterWindow()
                    // Nothing to tick for until the next window opens.
                    displayOffNoted = false
                    pairingGate.awaitOpen()
                }
            }
        }
    }

    /** libpebble3's user-facing errors, which the official app shows as a toast: logged at WARN here. A scan
     *  failure also goes into the open pairing window's PairStatus and, if it repeats, a desktop alert
     *  (`alerts.scan_failed`), so `watch pair` says why it finds nothing. */
    private fun startUserFacingErrors() {
        // Buffered: this collector suspends (a desktop alert), and libpebble3's error stream drops an event for
        // every subscriber while one lags, a language pack's failure among them (LanguageControl).
        libPebble.userFacingErrors.buffer(Channel.UNLIMITED).onEach { error ->
            if (error !is UserFacingError.FailedToScan) {
                log.warn { "libpebble3: ${error.message}" }
                return@onEach
            }
            val windowOpen = pairingGate.isOpen()
            val now = System.currentTimeMillis()
            val recorded = pairingGate.scanFailures.record(error.message, now, windowOpen)
            if (recorded.logWarn) log.warn { "libpebble3: ${error.message}" }
            else log.debug { "libpebble3 (repeated): ${error.message}" }
            if (windowOpen) pairingGate.scanFailures.note(now)?.let(::showPairingScanPause)
            if (recorded.alert && alertsAllow { it.alertsScanFailed }) withContext(Dispatchers.IO) {
                sendDesktopNotification(
                    "Pebble pairing can't search",
                    "${error.message}. stoandl keeps retrying while the pairing window is open; check that " +
                        "Bluetooth is on and working.",
                    appName = STOANDL_DESKTOP_ONLY_APP,
                )
            }
        }.launchIn(scope)
    }

    /** Say in PairStatus why the open pairing window can't discover ([note], a `pending:` string), or
     *  withdraw such a note with null. Only replaces the bare `pending:` or an earlier note — never a
     *  found watch, a code to confirm or a result — so it can't clobber real progress. */
    private fun showPairingScanPause(note: String?) {
        pairingState.updateAndGet { cur -> if (pairingSearching(cur)) (note ?: "pending:") else cur }
    }

    /** The pairing window is still searching: nothing found yet, possibly with a scan-pause note. */
    private fun pairingSearching(state: String = pairingState.get()): Boolean =
        state == "pending:" || state == PAIRING_PAUSED_BT_OFF || state == PAIRING_PAUSED_SLEPT ||
            state.startsWith(PAIRING_PAUSED_BLE_BUSY) || state.startsWith(PAIRING_SCAN_FAILED)

    /**
     * Diagnostic: warn (once) when an *external* process is holding a *sustained* Bluetooth discovery
     * while a bonded watch is trying to reconnect. A continuously-held active discovery starves the
     * controller's single scanner duty cycle, squeezing the passive accept-list windows BlueZ uses for
     * our standing `Device1.Connect()` — so a nearby watch can't reconnect even though everything on our
     * side is correct. This is invisible without a btmon snoop and once cost a long debugging session;
     * surfacing it turns a multi-hour mystery into a one-line hint. It cannot be *fixed* here (each
     * client owns its own discovery session — we can't stop another process's scan), only reported.
     *
     * `Adapter1.Discovering` is true whenever ANY client holds an *active* `StartDiscovery` session —
     * NOT for our own standing reconnect: that runs as a kernel accept-list passive scan which never
     * sets the property (BlueZ `discovering_callback()` returns early when no D-Bus discovery client is
     * registered). So `Discovering=true` with no scan of ours genuinely means a third party is scanning.
     * But its mere presence does NOT prove reconnection is blocked — a watch that just drifted out of
     * range reconnects fine once back, regardless of a coincidental external scan. We therefore only
     * alarm when the condition *persists* past [DISCOVERY_WARN_GRACE], the signature of a scan that is
     * actually monopolising the scanner rather than a brief overlap with a normal out-of-range drop.
     */
    private fun startDiscoveryInterferenceWarning() {
        scope.launch(Dispatchers.IO) {
            val conn = try {
                DBusConnectionBuilder.forSystemBus().withShared(false).build()
            } catch (e: Exception) {
                log.debug { "Discovery-interference monitor unavailable: ${e.message}" }
                return@launch
            }
            val hciAdapter = Regex("/org/bluez/hci\\d+$")
            fun externalDiscoveryActive(): Boolean {
                // Any of OUR OWN pairing-window scans (BLE or classic BR/EDR inquiry) sets Discovering
                // too — exclude both so we never read our own scan as external interference.
                if (libPebble.isScanningBle.value || libPebble.isScanningClassic.value) return false
                return try {
                    val objMgr = conn.getRemoteObject(ORG_BLUEZ, "/", ObjectManager::class.java)
                    objMgr.GetManagedObjects().any { (path, ifaces) ->
                        hciAdapter.matches(path.toString()) &&
                            variantValue(ifaces["org.bluez.Adapter1"]?.get("Discovering")) as? Boolean == true
                    }
                } catch (_: Exception) { false }
            }

            // Warn only after the (disconnected + external discovery) condition holds for the grace
            // window — a brief external scan overlapping a normal out-of-range drop never reaches it.
            val ticksToWarn = (DISCOVERY_WARN_GRACE / DISCOVERY_WARN_INTERVAL).toInt().coerceAtLeast(1)
            var warned = false
            var blockedTicks = 0
            var warnedScreenOff = false
            try {
                while (true) {
                    delay(DISCOVERY_WARN_INTERVAL)
                    val devices = libPebble.watchesNow()
                    val btOn = libPebble.bluetoothEnabled.value.enabled()
                    // Deep-sleep hosts: a discovery session left open while the display is off makes the
                    // controller report every advertiser nearby — with the watch link kept across suspend,
                    // each report wakes the phone. We can't stop another client's scan; say so once per
                    // display-off period. (Without a readable DRM display state isOn() is null: no warning.)
                    if (ScreenState.isOn() == false) {
                        if (!warnedScreenOff && btOn && externalDiscoveryActive()) {
                            warnedScreenOff = true
                            log.warn {
                                "Bluetooth discovery is running while the display is off (another process holds " +
                                    "Adapter1.Discovering) — on a phone that keeps the watch link across suspend " +
                                    "every advertising report wakes it. Close the Bluetooth settings/pairing window."
                            }
                        }
                    } else {
                        warnedScreenOff = false
                    }
                    if (devices.any { it is ConnectedPebbleDevice }) { warned = false; blockedTicks = 0; continue }
                    val haveBonded = devices.filterIsInstance<KnownPebbleDevice>().any { it !is ConnectedPebbleDevice }
                    if (haveBonded && btOn && externalDiscoveryActive()) {
                        blockedTicks++
                        if (!warned && blockedTicks >= ticksToWarn) {
                            warned = true
                            log.warn {
                                "Another process is running Bluetooth discovery (Adapter1.Discovering=true " +
                                    "and stoandl is not scanning) — it monopolizes the controller's scanner, " +
                                    "so the watch cannot reconnect. Close it (e.g. an open Bluetooth settings " +
                                    "or pairing window) or stop the scan."
                            }
                            // Desktop-only: it's posted while no watch is connected, so the notification
                            // catch-up would put it on the watch, stale, once the scan is gone.
                            if (alertsAllow { it.alertsBluetooth }) {
                                sendDesktopNotification(
                                    "Pebble blocked by a Bluetooth scan",
                                    "Another app is scanning for Bluetooth devices, which blocks your Pebble " +
                                        "from reconnecting. Close any open Bluetooth settings or pairing window.",
                                    appName = STOANDL_DESKTOP_ONLY_APP,
                                )
                            }
                        }
                    } else {
                        warned = false
                        blockedTicks = 0
                    }
                }
            } finally {
                conn.disconnect()
            }
        }
    }

    /**
     * The one place stoandl reacts to a bond that no longer works. Watches for the two broken-bond
     * directions, both INVISIBLE to libpebble's normal device state:
     *
     * 1. Unpaired ON THE WATCH (host still bonded; also a wiped watch): the still-Trusted bond makes
     *    BlueZ reconnect then immediately disconnect with an authentication failure (the watch rejects
     *    the bond), every few seconds — INVISIBLE to libPebble.watches. BlueZ reports each as a
     *    `org.bluez.Device1.Disconnected` signal with reason `org.bluez.Reason.Authentication`; an
     *    out-of-range drop instead carries `org.bluez.Reason.Timeout` and is ignored. After
     *    [BROKEN_BOND_FLAPS] auth-failure disconnects within [BROKEN_BOND_WINDOW] for a known
     *    not-fully-connected watch, NOTIFY with a one-tap Re-pair action. Never auto-forgets here — the
     *    user may just re-pair — and a watch that reaches a full session (ConnectedPebbleDevice) has its
     *    count cleared. Requires BlueZ >= 5.83 for the signal; older BlueZ gets no watch-side detection.
     *
     * 2. Pairing removed ON THE HOST (e.g. `bluetoothctl remove`): the device object is present but
     *    reports Paired=false ([bluezBondGenuinelyRemoved]; an ABSENT object is "away", not removed). The
     *    watch can NEVER reconnect without a fresh pair, so after [HOST_BOND_LOST_GRACE] (and not
     *    mid-pairing) we DO forget it — stopping libpebble's futile connect loop — and notify the user to
     *    unpair on the watch + re-pair. Safe to forget because, unlike (1), the bond is already gone, not
     *    maybe-good. `bluetoothctl remove` deletes the object itself, though, so this fires only once
     *    BlueZ re-creates it (a discovery scan — ours runs only in a pairing window — or another
     *    client's). Until then the watch sits in a FailedToConnect retry loop with no alert — a
     *    known gap, accepted over forgetting a watch whose object is merely absent.
     *
     * Rules. Deleting a good bond is far worse than reacting slowly to a dead one (the user must then
     * unpair on the watch too), so:
     * - A bond is NEVER deleted because connecting failed. libpebble3's `connectionFailureInfo` is not a
     *   bond signal: an away watch never fails at all (the standing Device1.Connect just keeps arming),
     *   and [ConnectionFailureReason.FailedToConnect] only means the device object was missing or
     *   unreadable — adapter absent or unconfigured (hci_uart reload, pmOS bootmac), bluetoothd
     *   restarting, a dead D-Bus client — never "the watch rejected the bond". The count also lives
     *   until the next full session, so it can't tell "failed while the adapter was gone" from "failing
     *   now". A watch that rejects the bond never reaches that counter at all (it churns below
     *   libpebble, see 1). The former stale-bond reaper keyed off that count and removed a good bond
     *   0.1 s after the watch had reconnected from an adapter reload; it was removed for that reason.
     * - Watch-side loss (1) only notifies. The bond is deleted only when the user taps Re-pair (or runs
     *   `stoandl watch repair`) — that is the "clear pairing" action.
     * - Host-side loss (2) forgets on its own, but only once BlueZ itself no longer holds the bond (and
     *   has an object for the watch again), so nothing that works is deleted.
     * - Adapter away and back (rfkill, `systemctl restart bluetooth`, hci_uart reload): the device objects
     *   vanish (neither signal can fire) and come back still Paired, so neither path acts.
     */
    private fun startChurnDetector() {
        val drops = ConcurrentHashMap<String, MutableList<Long>>() // device object path -> drop timestamps
        val notifiedAt = ConcurrentHashMap<String, Long>()         // path -> when we last (re-)notified
        val notifId = ConcurrentHashMap<String, UInt32>()          // path -> live notification id (replace/close)
        val unbondedSince = ConcurrentHashMap<String, Long>()      // path -> first poll the host bond was gone
        scope.launch(Dispatchers.IO) {
            val conn = try {
                DBusConnectionBuilder.forSystemBus().withShared(false).build()
            } catch (e: Exception) {
                log.debug { "Churn detector unavailable: ${e.message}" }
                return@launch
            }
            try {
                // Record every org.bluez.Device1 Disconnected(reason=Authentication), keyed by device path:
                // a host-side teardown because the watch rejected the bond (unpaired ON THE WATCH). This is
                // the precise broken-bond signal — out-of-range drops carry Reason.Timeout instead and are
                // NOT recorded, so a far watch never trips. (BlueZ >= 5.83; older BlueZ never emits it.)
                val rule = DBusMatchRuleBuilder.create()
                    .withType("signal").withInterface("org.bluez.Device1")
                    .withMember("Disconnected").build()
                conn.addGenericSigHandler(rule) { msg: DBusSignal ->
                    try {
                        val path = msg.getPath() ?: return@addGenericSigHandler
                        if (!path.contains("/dev_")) return@addGenericSigHandler
                        val params = msg.getParameters() ?: return@addGenericSigHandler
                        val reason = params.getOrNull(0) as? String ?: return@addGenericSigHandler
                        if (reason == "org.bluez.Reason.Authentication") {
                            drops.getOrPut(path) { java.util.Collections.synchronizedList(ArrayList()) }
                                .add(System.currentTimeMillis())
                        }
                    } catch (_: Exception) {}
                }
                // A full Pebble session (ConnectedPebbleDevice) PROVES the bond is intact, so clear that
                // watch's auth-failure history and any active alert the instant one happens. The reason
                // string already discriminates broken-bond (Authentication) from out-of-range (Timeout);
                // this is the belt-and-suspenders clear for the edge case where a transient auth-failure
                // is followed by a successful reconnect. Done continuously (not just at the 15s poll).
                scope.launch {
                    libPebble.watches.collect { list ->
                        list.filterIsInstance<ConnectedPebbleDevice>().forEach { w ->
                            (w.identifier as? PebbleBleIdentifier)?.asString
                                ?.let { bluezObjectPath(it) }?.let { p ->
                                    drops.remove(p)
                                    notifId.remove(p)?.let { closeChurnNotification(it) }
                                    notifiedAt.remove(p)
                                }
                        }
                    }
                }
                // Poll: a known watch that's NOT fully connected yet keeps dropping = the broken-bond churn.
                while (true) {
                    delay(15.seconds)
                    val now = System.currentTimeMillis()
                    val watchByPath = libPebble.watchesNow().filterIsInstance<KnownPebbleDevice>()
                        .filter { it !is ConnectedPebbleDevice }
                        .mapNotNull { w ->
                            (w.identifier as? PebbleBleIdentifier)?.asString
                                ?.let { bluezObjectPath(it) }?.let { p -> p to w }
                        }.toMap()
                    drops.keys.retainAll(watchByPath.keys) // forget paths now fully connected / unknown
                    unbondedSince.keys.retainAll(watchByPath.keys)
                    // A watch that left the not-connected set (fully connected now, or gone): clear its alert.
                    for (path in notifId.keys - watchByPath.keys) {
                        notifId.remove(path)?.let { closeChurnNotification(it) }
                        notifiedAt.remove(path)
                    }
                    for ((path, w) in watchByPath) {
                        // The OTHER direction: the host has NO BlueZ pairing for this known watch (its
                        // Device1 object reports Paired=false). It can't reconnect without a fresh pair, so
                        // once that's held past the grace (and we're not mid-pairing, when the bond is
                        // briefly absent by design) forget it — which stops libpebble's futile connect
                        // loop — and tell the user how to bring it back.
                        val id = w.identifier as? PebbleBleIdentifier
                        // Only forget on a CONFIRMED host-side removal (device present + Paired=false),
                        // not when the BLE object is merely absent (rotating RPA, a Classic-driven watch,
                        // adapter away, or `bluetoothctl remove` until BlueZ re-creates it) — that's away.
                        if (id != null && !pairingGate.isOpen() &&
                            bluezObjectPath(id.asString)?.let { bluezBondGenuinelyRemoved(it) } == true) {
                            val since = unbondedSince.getOrPut(path) { now }
                            if (now - since >= HOST_BOND_LOST_GRACE.inWholeMilliseconds) {
                                notifyHostBondLost(w)
                                bluezObjectPath(id.asString)?.let(::removeBluezBond)
                                bondCache.remove(id.asString)
                                w.forget()
                                unbondedSince.remove(path); drops.remove(path)
                                notifId.remove(path)?.let { closeChurnNotification(it) }; notifiedAt.remove(path)
                            }
                            continue // unbonded → not the flap case
                        }
                        unbondedSince.remove(path) // host bond present again → reset the grace timer

                        val list = drops[path] ?: continue
                        val recent = synchronized(list) {
                            list.removeAll { now - it > BROKEN_BOND_WINDOW.inWholeMilliseconds }; list.size
                        }
                        if (recent >= BROKEN_BOND_FLAPS) {
                            // Re-show on first detection, then every RENOTIFY_INTERVAL while it persists.
                            // replaces_id updates the SAME notification in place — it alerts but never stacks.
                            val last = notifiedAt[path]
                            if (last == null || now - last >= RENOTIFY_INTERVAL.inWholeMilliseconds) {
                                notifiedAt[path] = now
                                notifId[path] = notifyBrokenBond(w, notifId[path] ?: UInt32(0))
                            }
                        } else if (recent == 0) {
                            // Churn stopped (watch went out of range / quiet) — clear the alert.
                            notifId.remove(path)?.let { closeChurnNotification(it) }
                            notifiedAt.remove(path)
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
        }
    }

    /** (Re-)post the broken-bond alert. [replacesId] overwrites the existing one in place (0 = new). Returns its id. */
    private fun notifyBrokenBond(device: KnownPebbleDevice, replacesId: UInt32): UInt32 {
        val name = device.displayName()
        log.warn {
            "Broken-bond detector: $name — BlueZ reports repeated authentication-failure disconnects " +
                "(Reason.Authentication); the watch has unpaired on its side. Notifying; not forgetting it on its own."
        }
        if (!alertsAllow { it.alertsPairing }) return UInt32(0)
        return sendActionableNotification(
            "Pebble won't stay connected",
            "$name keeps connecting then dropping without finishing — if you unpaired it on the watch, " +
                "tap Re-pair (or run: stoandl watch repair \"$name\") and put the watch in pairing mode.",
            actionLabel = "Re-pair",
            replacesId = replacesId,
        ) { repairByName(name) }
    }

    /** Host has no BlueZ pairing for this watch (e.g. `bluetoothctl remove`). We've already forgotten it
     *  (it could never reconnect as-is); tell the user the one path back. The watch still holds its own
     *  bond, so it must be unpaired there first — only then does Pair (or 'stoandl watch pair') take. */
    private fun notifyHostBondLost(device: KnownPebbleDevice) {
        val name = device.displayName()
        log.warn {
            "Host bond lost for $name — BlueZ has no pairing (removed on this computer). Forgetting it; " +
                "the watch must be unpaired on its side and re-paired to reconnect."
        }
        if (!alertsAllow { it.alertsPairing }) return
        sendActionableNotification(
            "Pebble pairing removed",
            "$name's pairing was removed on this computer. To reconnect, unpair it on the watch " +
                "(Settings → Bluetooth), then tap Pair (or run: stoandl watch pair).",
            actionLabel = "Pair",
        ) { openPairingWindow() }
    }

    /** Close a churn notification once the watch reconnects / goes away (session bus, same conn as Notify). */
    private fun closeChurnNotification(id: UInt32) {
        if (id == UInt32(0)) return
        try {
            notifConn?.getRemoteObject(
                "org.freedesktop.Notifications", "/org/freedesktop/Notifications",
                FreedesktopNotifications::class.java,
            )?.CloseNotification(id)
        } catch (e: Exception) {
            log.debug { "closeChurnNotification failed: ${e.message}" }
        }
    }

    /** BlueZ numeric-comparison callback (runs on the agent's dispatch thread). Refused unless [mayPair].
     *  On a client-initiated pairing window (Pair/Repair) we surface the code as `confirm:<code>` and block
     *  until the user accepts/declines via [StoandlControl.ConfirmPairing] (or the timeout declines); on a
     *  notification's re-pair window we accept and just surface the code for display. A declined or
     *  timed-out answer stays final: [refusePairing] stops libpebble3 from retrying that watch, and a retry
     *  once the window has closed is refused like any other pairing outside a window. */
    private fun onPairingConfirm(device: String, code: String): Boolean {
        if (!mayPair(device, "pairing (code $code)")) return false
        if (!requireConfirm.get()) {
            pairingState.set("pending:Confirm code $code on the watch")
            return true
        }
        pairingState.set("confirm:$code")
        return when (pairingConfirmation.awaitDecision(code, PAIRING_CONFIRM_TIMEOUT_MS)) {
            PairingConfirmation.Decision.ACCEPT -> { pairingState.set("pending:Completing pairing…"); true }
            PairingConfirmation.Decision.DECLINE -> {
                refusePairing(device)
                pairingResult.get()?.complete("error:Pairing declined"); false
            }
            PairingConfirmation.Decision.TIMEOUT -> {
                refusePairing(device)
                pairingResult.get()?.complete("timeout:Pairing confirmation timed out"); false
            }
        }
    }

    /** The user declined (or let time out) the pairing with BlueZ [device]. Left alone, libpebble3 would
     *  retry it for as long as the daemon runs — a pairing request on the watch every few seconds: the
     *  window's requestConnection set the watch's connection goal, a failed pairing doesn't clear it
     *  (WatchManager's upstream "if only a scanresult, set goal = false" TODO), and startAutoConnect's
     *  give-up only sees watches that aren't connecting. So drop that goal (a watch known only from the
     *  scan is then pruned by the next scan). A retry that reaches the agent after the window has closed
     *  is refused by [mayPair]. */
    private fun refusePairing(device: String) {
        val watch = pebbleAt(device) ?: return
        log.info { "Pairing with ${watch.displayName()} declined — not retrying it (run 'stoandl watch pair' to pair it after all)" }
        watchConnector.requestDisconnection(watch.identifier)
    }

    /** The Pebble libpebble3 has (known, or found by a pairing window's scan) at BlueZ device path
     *  [device], or null for any other device. */
    private fun pebbleAt(device: String): PebbleDevice? =
        loadedWatches().firstOrNull { d ->
            when (val id = d.identifier) {
                is PebbleBleIdentifier -> bluezObjectPath(id.asString) == device
                is PebbleBtClassicIdentifier ->
                    device.endsWith("/dev_" + id.macAddress.replace(':', '_'), ignoreCase = true)
                else -> false
            }
        }

    /** The watches once libpebble3 has loaded them, else none: for the BlueZ agent and shutdown, which can
     *  run while init() is still building libpebble3. */
    private fun loadedWatches(): List<PebbleDevice> =
        if (::libPebble.isInitialized) libPebble.watchesIfLoaded().orEmpty() else emptyList()

    /** Whether the pairing agent may let [device] bond: only a Pebble ([pebbleAt]) and only while a
     *  pairing window is open. The agent is the system's default one, so without this any nearby device
     *  that knows the adapter's address could bond at any time — and then, as a bonded device, open a
     *  profile such as HID. */
    private fun mayPair(device: String, what: String): Boolean {
        val reason = when {
            pebbleAt(device) == null -> "not a Pebble stoandl knows"
            !pairingGate.isOpen() -> "no pairing window is open (run 'stoandl watch pair')"
            else -> return true
        }
        log.info { "Refusing $what with $device — $reason" }
        return false
    }

    /** Re-pair ONE specific watch by name: forget just it (state + Trusted intent + BlueZ bond) and
     *  open the pairing window — used by the broken-bond notification's Re-pair button. Multi-watch safe. */
    private fun repairByName(name: String) {
        val match = libPebble.watchesNow().filterIsInstance<KnownPebbleDevice>()
            .firstOrNull { it.displayName().equals(name, ignoreCase = true) } ?: return
        (match.identifier as? PebbleBleIdentifier)?.let { id ->
            bluezObjectPath(id.asString)?.let(::removeBluezBond)
            bondCache.remove(id.asString)
        }
        match.forget()
        openPairingWindow()
    }

    /** Opens the pairing window (the same gate 'stoandl watch pair' uses) so a watch in pairing mode re-pairs. */
    private fun openPairingWindow() {
        synchronized(pairingGate) {
            // A running `watch pair`/`repair` window already discovers and pairs, and asks the user to
            // confirm: leave it in charge.
            if (pairingGate.isOpen() && pairingResult.get() != null) {
                log.info { "Pairing window already open (a 'watch pair' is running) — not opening another" }
                return
            }
            // A monitored window whose gate has closed may still be in its grace: detach its monitor, so
            // that its end neither closes this window nor declines a pairing in it, and decline what it
            // left parked, as its end would have. This window auto-accepts.
            if (pairingResult.getAndSet(null) != null) pairingConfirmation.decide(false)
            requireConfirm.set(false)
            pairingGate.open()
            pairingState.set("pending:")
        }
        log.info { "Pairing window opened via notification action (${PAIRING_WINDOW_MS / 1000}s)" }
    }

    /**
     * Long-lived session-bus listener for org.freedesktop.Notifications.ActionInvoked, so a
     * notification we send with an action button (see [sendActionableNotification]) can run a callback
     * when the user taps it.
     */
    private fun startNotificationActionListener() {
        scope.launch(Dispatchers.IO) {
            val conn = try {
                openSessionBus()
            } catch (e: Exception) {
                log.debug { "Notification action listener unavailable: ${e.message}" }
                return@launch
            }
            try {
                conn.addSigHandler(FreedesktopNotifications.ActionInvoked::class.java) { sig ->
                    notificationActions.remove(sig.id)?.let { cb ->
                        log.info { "Notification action '${sig.action_key}' invoked (id=${sig.id})" }
                        try { cb(sig.action_key) } catch (e: Exception) { log.warn { "notification action handler failed: ${e.message}" } }
                    }
                }
                notifConn = conn
                awaitCancellation()
            } finally {
                notifConn = null
                conn.disconnect()
            }
        }
    }

    /**
     * Whether stoandl may raise one of its **own** desktop alerts right now (see the `alerts.*` config
     * keys). The master `alerts.enabled` gates every kind; [perEvent] is the kind's own switch. Read off
     * the live config, so a GUI toggle takes effect immediately.
     *
     * Turning an alert off silences the *popup* only — the underlying condition is still logged at WARN
     * (and still surfaces in `stoandl support`), so a muted alert never hides a diagnosis. The
     * firmware-update alert is deliberately NOT covered here: it has its own, older `firmware.notify`
     * key because it also drives a watch notification with an Update button.
     */
    private fun alertsAllow(perEvent: (StoandlConfig) -> Boolean): Boolean {
        val cfg = config
        return cfg.alertsEnabled && perEvent(cfg)
    }

    /** `alerts.battery_full`: a watch reached 100 %. The desktop copy is not bridged; the watch gets its own
     *  through [WatchNotifier] (so per-app mute of "stoandl" applies there). */
    private fun announceBatteryFull(watchName: String) {
        if (!alertsAllow { it.alertsBatteryFull }) return
        val title = "Watch fully charged"
        val body = "$watchName is fully charged"
        scope.launch {
            sendDesktopNotification(title, body, appName = STOANDL_DESKTOP_ONLY_APP, icon = "battery-full-charged")
            runCatching {
                watchNotifier.push(NotifRequest(appName = "stoandl", title = title, body = body), ownerId = "desktop", ownerToken = null)
            }.onFailure { log.warn(it) { "battery-full watch notification failed" } }
        }
    }

    /**
     * Posts a desktop notification carrying a single action button; [onInvoke] runs when it's tapped.
     * timeout=0 so it persists until acted on/dismissed. Falls back to a plain notification if the
     * action listener isn't up — the body's "run: stoandl watch pair|repair" hint is then the recovery path.
     * Always [STOANDL_DESKTOP_ONLY_APP]: the button only works on the host, the watch gets its own direct
     * notification where it needs one (firmware), and the connectivity alerts (broken bond, pairing
     * removed) are posted while that watch can't connect — bridged, the notification catch-up would put
     * them on a watch after it reconnects, stale.
     */
    private fun sendActionableNotification(
        summary: String,
        body: String,
        actionLabel: String,
        replacesId: UInt32 = UInt32(0),
        onInvoke: () -> Unit,
    ): UInt32 = sendDesktopPrompt(summary, body, listOf("repair" to actionLabel), replacesId) { onInvoke() }

    /** A desktop notification with [actions] (key to label); [onAction] gets the chosen key. Tagged so the
     *  monitor doesn't bridge it to the watch. */
    private fun sendDesktopPrompt(
        summary: String,
        body: String,
        actions: List<Pair<String, String>>,
        replacesId: UInt32 = UInt32(0),
        onAction: (String) -> Unit,
    ): UInt32 {
        val conn = notifConn ?: run {
            sendDesktopNotification(summary, body, STOANDL_DESKTOP_ONLY_APP); return UInt32(0)
        }
        return try {
            val id = conn.getRemoteObject(
                "org.freedesktop.Notifications", "/org/freedesktop/Notifications",
                FreedesktopNotifications::class.java,
            ).Notify(STOANDL_DESKTOP_ONLY_APP, replacesId, "phone", summary, body, actions.flatMap { listOf(it.first, it.second) }, emptyMap(), 0)
            notificationActions[id] = onAction
            id
        } catch (e: Exception) {
            log.warn { "sendActionableNotification failed: ${e.message}" }
            sendDesktopNotification(summary, body, STOANDL_DESKTOP_ONLY_APP)
            UInt32(0)
        }
    }

    /** Withdraws a notification [sendDesktopPrompt] showed (nothing for id 0, one it couldn't show). */
    private fun closeDesktopNotification(id: UInt32) {
        if (id.toLong() == 0L) return
        notificationActions.remove(id)
        notifConn?.getRemoteObject("org.freedesktop.Notifications", "/org/freedesktop/Notifications",
            FreedesktopNotifications::class.java)?.CloseNotification(id)
    }

    private fun startCallMonitors() {
        val arbiter = callArbiter.get() ?: return
        val answerOnSpeaker = { configStore.current().callAnswerOnSpeaker }
        try {
            ModemManagerCallMonitor(arbiter, scope, contactResolver, dialerNameCache, missedCallLog, answerOnSpeaker).start()
            log.info { "ModemManager call monitor started" }
        } catch (e: Exception) {
            log.warn(e) { "Failed to start ModemManager call monitor (telephony notifications disabled)" }
        }
        NeoChatCallMonitor(scope, arbiter, missedCallLog, answerOnSpeaker,
            holdAwake = { why -> sleepGuard?.holdAwake(why) ?: AutoCloseable {} }).start()
    }

    /**
     * Weather goes out in the watch's units (`unitsDistance`), but that row reaches the watch only once
     * something has written it, and libpebble3 reads a missing row as metric while the watch keeps its
     * factory default (miles). So write the host's value once, when libpebble3 has no row yet — never
     * over one: its timestamp is what lets a units change made on the watch win. (Re-stamping it on every
     * weather start or reconfigure made such a change look stale, pushed the host's old value back over
     * it, and re-sent the row each time.)
     */
    private suspend fun seedWatchUnits() {
        if (healthSettingsDao.getEntryFlow(UNITS_DISTANCE_KEY).first() != null) return
        val imperial = libPebble.healthSettings.first().imperialUnits
        libPebble.updateImperialUnits(imperial)
        log.info { "Watch units: none stored yet — wrote ${if (imperial) "imperial" else "metric"} so weather and the watch agree" }
    }

    /** (Re)start or stop weather sync against the current config — at boot and on SetSyncEnabled/SetConfig.
     *  Idempotent: stops any running instance, then starts a fresh one when `weather.enabled` is on and a
     *  source is configured. A weather.* config change re-runs this (rebuilds with the new locations/pins/etc). */
    private fun applyWeather() {
        weatherSyncRef.getAndSet(null)?.stop()
        val hasSource = config.weatherLocationSource != WeatherLocationSource.MANUAL
        if (!config.weatherEnabled) {
            log.info { "Weather sync off (weather.enabled=false)" }
            return
        }
        if (config.weatherLocations.isEmpty() && !config.weatherGps && !hasSource) {
            log.info { "Weather sync disabled (no weather.locations, no source, weather.gps off)" }
            return
        }
        val gps = if (config.weatherGps) geoClue::current else null
        val deSource = when (config.weatherLocationSource) {
            WeatherLocationSource.MANUAL -> null
            WeatherLocationSource.GNOME -> DeLocationSource(DeLocationSource.Mode.GNOME, "")
            WeatherLocationSource.COMMAND -> DeLocationSource(DeLocationSource.Mode.COMMAND, config.weatherLocationCommand)
        }
        val extraLocations: (suspend () -> List<StoandlConfig.WeatherLocation>)? =
            if (deSource != null) ({ deSource.locations() }) else null
        val ws = WeatherSync(
            libPebble = libPebble,
            parentScope = scope,
            locations = config.weatherLocations,
            intervalMinutes = config.weatherIntervalMinutes,
            gps = gps,
            gpsFallbackName = config.weatherGpsName,
            reverseGeocodeEnabled = config.weatherReverseGeocode,
            extraLocations = extraLocations,
            weatherPins = config.weatherPins,
            onSynced = { stampSync("weather") },
            wakeups = wakeups(),
            firmware = ::lastKnownFirmware,
            backlightSunTimes = config.weatherBacklightSunTimes,
            publishedPlaces = forecastPlaces,
        )
        scope.launch {
            runCatching { seedWatchUnits() }.onFailure { log.warn { "Could not sync the watch's units: ${it.message}" } }
        }
        ws.start()
        weatherSyncRef.set(ws)
        log.info {
            "Weather sync started: ${config.weatherLocations.size} manual location(s)" +
                (if (hasSource) " + ${config.weatherLocationSource} source" else "") +
                (if (config.weatherGps) " + GPS current location" else "") +
                ", every ${config.weatherIntervalMinutes}m" +
                (if (config.weatherPins) ", timeline pins on" else ", timeline pins off") +
                (if (config.weatherBacklightSunTimes) ", night backlight follows the sun" else "")
        }
    }

    /** The live Linux calendar reader, ALWAYS constructed (even with no source yet) and bound as the
     *  SystemCalendar — so adding the FIRST source via the GUI/CLI takes effect without a restart. Its
     *  source list + watch dirs are read live from config on each enumeration. */
    private fun buildCalendarSync(): LinuxSystemCalendar =
        LinuxSystemCalendar(
            sources = ::currentCalendarSources,
            intervalMinutes = { config.calendarSyncIntervalMinutes },
            watchDirs = ::calendarWatchDirs,
            syncLocks = ::calindoriSyncLocks,
            isEnabled = { config.calendarEnabled },
            onSync = { stampSync("calendar") },
            onRefresh = { scope.launch { todoWriter.flush() } },
            wakeups = lateWakeups,
            storedCalendars = { libPebbleRef.get()?.calendars()?.first().orEmpty() },
            memory = CalendarMemory(File(StoandlConfig.configDir(), "calendar-memory.json")),
        )

    /** The one path a to-do takes (an extension's `addTodo`, D-Bus `AddTodo`): read its due, then write it. */
    private suspend fun addTodo(title: String, due: String, note: String): TodoWriter.Result {
        val zone = ZoneId.systemDefault()
        val dueAt = due.trim().takeIf { it.isNotEmpty() }?.let {
            TodoDue.parse(it, zone) ?: return TodoWriter.Result.Failed("due '$it' is not YYYY-MM-DD or YYYY-MM-DDTHH:MM")
        }
        // The due as read, so a wrong zone or a day taken for a moment shows in the log.
        return todoWriter.add(NewTodo(title.trim(), dueAt, note.trim()))
            .also { log.info { "To-do${dueAt?.let { d -> " (due ${d.describe(zone)})" } ?: ""}: $it" } }
    }

    /** The `calendar.todos` options besides off: the lists the last sync found (labelled with their host, or
     *  as on this device), then a hand-set target that isn't among them, so it shows instead of reading as off. */
    private fun todoListOptions(): List<Pair<String, String>> {
        val found = calendarSyncRef.get()?.todoLists().orEmpty().map { rc ->
            val where = if (rc.platformId.startsWith("/")) "this device"
                else runCatching { java.net.URI(rc.platformId).host }.getOrNull() ?: "CalDAV"
            rc.platformId to "${rc.name} ($where)"
        }.sortedBy { it.second.lowercase() }
        val current = configStore.current().calendarTodos
        return if (current.isEmpty() || found.any { it.first == current }) found else found + (current to current)
    }

    /** Assemble the calendar sources from the CURRENT config (read live, so source CRUD takes effect on
     *  the next refresh). Local .ics/discovery are egress-free; iCal URLs and CalDAV are opt-in egress.
     *  CalDAV passwords are resolved per sync from [secretStore], never from config. */
    private fun currentCalendarSources(): List<CalendarSource> {
        val cfg = configStore.current()
        val sources = mutableListOf<CalendarSource>()
        if (cfg.calendarIcsPaths.isNotEmpty()) sources += IcsPathSource(cfg.calendarIcsPaths, calendarHealth)
        if (cfg.calendarDiscover) sources += DiscoverySource()
        if (cfg.calendarIcalUrls.isNotEmpty()) sources += IcalUrlSource(cfg.calendarIcalUrls, calendarHttpClient, calendarHealth)
        if (cfg.calendarCalDav.isNotEmpty()) {
            sources += CalDavSource(
                cfg.calendarCalDav.map { CalDavSource.Entry(it.id, it.url, it.username) },
                calendarHttpClient, secretStore, calendarHealth,
            )
        }
        return sources
    }

    /** Directories file-watched for near-instant .ics updates: each ics_paths dir, the parent dir of each
     *  ics_paths file, plus the discovery dirs and those of Calindori's calendars (from the CURRENT config).
     *  Network sources use the ticker. */
    private fun calendarWatchDirs(): List<File> {
        val cfg = configStore.current()
        return buildList {
            cfg.calendarIcsPaths.map(::File).forEach { f -> add(if (f.isDirectory) f else f.parentFile) }
            if (cfg.calendarDiscover) {
                addAll(calendarDiscoveryDirs())
                calindoriCalendars().forEach { add(it.file.parentFile) }
            }
        }.filterNotNull().distinct()
    }

    /** Run [action] on each fresh watch connect — the false→true edge of "any device connected".
     *  Returns the collector [Job] so callers that need to stop it at runtime (e.g. applyHealth) can. */
    private fun onFreshConnect(action: suspend () -> Unit): Job =
        libPebble.watches
            .map { devices -> devices.any { it is ConnectedPebbleDevice } }
            .distinctUntilChanged()
            .onEach { connected -> if (connected) action() }
            .launchIn(scope)

    /** Flags each BLE watch for remote wakeup as it connects, on a kernel that keeps links across suspend;
     *  see [WakeOnWatch]. Every fresh connect, so a re-pair's new BlueZ device object gets it too. */
    private fun startWakeOnWatch() {
        val wake = WakeOnWatch.forThisKernel() ?: return
        var linked = emptySet<String>()
        libPebble.watches
            .map { devices ->
                devices.filterIsInstance<ConnectedPebbleDevice>()
                    .mapNotNull { (it.identifier as? PebbleBleIdentifier)?.let { id -> bluezObjectPath(id.asString) } }
                    .toSet()
            }
            .distinctUntilChanged()
            .onEach { now ->
                val fresh = now - linked
                linked = now
                fresh.forEach { path -> withContext(Dispatchers.IO) { wake.ensure(path) } }
            }
            .launchIn(scope)
    }

    /** Resume signal for the wall-clock schedulers (weather, calendar, firmware check); see [SleepGuard]. */
    private fun wakeups(): Flow<Unit> = sleepGuard?.resumed ?: NoWakeups

    /** [wakeups] for an object built before the sleep guard (libpebble3's graph takes it, the guard needs the
     *  graph): looked up at each collection, which only starts once libpebble3 runs, so the guard's resumes
     *  reach it. */
    private val lateWakeups: Flow<Unit> = flow { emitAll(wakeups()) }

    /** What a suspend should still wait for — polled by [SleepGuard] after logind's PrepareForSleep(true).
     *  Null when nothing is owed to or awaited from the watch.
     *
     *  Deliberately NOT "a (re)connect/negotiation is in progress": on a kernel that drops every link at
     *  suspend (Mode A) the watch reconnects after every wake, so holding each suspend for that handshake
     *  would roughly double the phone's awake time for nothing — the link drops again right after. Real
     *  deliveries still count: their PPoG packets, unsent notification records and the BlobDB transfer in
     *  flight show up in [linkActivity]. */
    private fun pendingWatchWork(): String? {
        // While paused by hand, Quiet Time ending reconnects nothing: don't wait for that reconnect.
        val quietTime = quietTimeLink?.pendingDescription()
            ?.takeUnless { manualDisconnect.held && it.startsWith("reconnect") }
        val parts = listOfNotNull(manualDisconnectPending(), quietTime, voiceProvider.pendingDescription(), watchTraffic())
        return if (parts.isEmpty()) null else parts.joinToString("; ")
    }

    /** Notifications and packets owed to or awaited from the watch; see [pendingWatchWork]. A notification
     *  queued while a pause (Quiet Time, manual disconnect) holds the link off can't be delivered, so it
     *  isn't waited for. */
    private fun watchTraffic(): String? {
        val parts = buildList {
            if (::watchNotifier.isInitialized && !linkPaused()) {
                watchNotifier.pendingDescription(NOTIFICATION_PICKUP_GRACE_MS)?.let(::add)
            }
            if (linkActivity.busy.value) add(linkActivity.summary())
        }
        return if (parts.isEmpty()) null else parts.joinToString("; ")
    }

    /** For the Quiet Time pause: [watchTraffic] plus the records still to sync that a suspend doesn't wait
     *  for (pins, weather, apps, settings), so a pause doesn't cut a sync in two and hold the rest until
     *  the window ends. */
    private fun quietTimeOwed(): String? =
        listOfNotNull(watchTraffic(), linkActivity.backlogSummary()?.let { "to sync: $it" })
            .joinToString("; ").ifEmpty { null }

    private fun watchUpdateRunning(): Boolean =
        System.currentTimeMillis() - lastWatchOpMs < WATCH_OP_GRACE.inWholeMilliseconds

    private fun linkPaused(): Boolean = quietTimeLink?.held == true || manualDisconnect.held

    /** For the sleep guard: the manual disconnect's own teardown, still running. */
    private fun manualDisconnectPending(): String? =
        if (manualDisconnect.held && libPebble.watchesNow().any { it is ActiveDevice }) "manual disconnect" else null

    /** Why the watch link must stay up whatever the Quiet Time pause wants, or null. */
    private fun linkNeeded(): String? = when {
        pairingGate.isOpen() -> "pairing window open"
        watchUpdateRunning() -> "watch update running"
        libPebble.currentCall.value != null -> "call in progress"
        else -> null
    }

    /**
     * Datalog send policy (DataLogging SetSendEnabled, 0x8B). With `power.pause_datalog_screen_off` the
     * watch's datalog sends — health data and custom-app datalog — are paused while the display is off
     * and resumed when it comes on: on a phone that keeps the watch link across suspend that removes the
     * ~4 watch-initiated wakes per hour of PebbleOS's 15-minute datalog flush (the watch spools meanwhile).
     *
     * The flag lives in watch RAM (PebbleOS `s_sends_enabled_pp`) and survives a disconnect, so every fresh
     * connect sends the wanted state — also with the option off, so turning the option off (or stoandl
     * dying while paused) can't leave a watch that never sends its data again. Transitions follow the
     * shared [displayState] while awake, and are settled right before each suspend ([beforeSleep]).
     *
     * The option is read live (Settings → Deep sleep applies it without a restart): turned on, a dark
     * display pauses the watch at the next sample; turned off while paused, the watch is resumed at once
     * instead of staying paused until its next fresh connect. With the option off the display isn't
     * followed at all, so it costs no wakeups.
     *
     * A resume once data has been held for [DATALOG_FLUSH_MIN_HELD] (counted from the first pause since the
     * watch last sent everything, so short dark periods add up; also the resume that follows turning the
     * option off) asks each watch for its backlog right away; see [DatalogPause].
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun startDatalogPolicy() {
        onFreshConnect { pushDatalogSendState(datalogSendWanted(), "watch connected", force = true) }
        if (config.powerPauseDatalogScreenOff) {
            log.info { "Datalog sends paused while the display is off (power.pause_datalog_screen_off)" }
        }
        configStore.updates.map { it.powerPauseDatalogScreenOff }.distinctUntilChanged()
            .flatMapLatest { pause -> if (pause) displayState.on.map { it != false } else flowOf(true) }
            .onEach { pushDatalogSendState(it, "display state") }
            .launchIn(scope)
    }

    private fun datalogSendWanted(): Boolean = !(config.powerPauseDatalogScreenOff && ScreenState.isOn() == false)

    /** SleepGuard hook, run first on every PrepareForSleep(true):
     *  - stop our own discovery (a pairing-window BLE scan / BR/EDR inquiry). The kernel pauses discovery
     *    for the suspend but resumes it on wake, and with the link kept across suspend every advertising
     *    report would be a wake; the scan loops restart it only after the resume (they skip while
     *    `hostSuspending`, so their 2 s tick can't race the suspend) and only if the window is still open;
     *  - settle the datalog state (a display that just went dark may not have been sampled yet); the packet
     *    then drains like any other pending PPoG traffic. */
    private suspend fun beforeSleep() {
        if (libPebble.isScanningBle.value) libPebble.stopBleScan()
        if (libPebble.isScanningClassic.value) libPebble.stopClassicScan()
        if (config.powerPauseDatalogScreenOff) pushDatalogSendState(datalogSendWanted(), "before suspend")
    }

    private suspend fun pushDatalogSendState(enabled: Boolean, why: String, force: Boolean = false) {
        if (!force && datalogSendState == enabled) return
        val watches = libPebble.watchesNow().filterIsInstance<ConnectedPebbleDevice>()
        if (watches.isEmpty()) return
        val pausedFor = datalogPause.update(enabled, System.currentTimeMillis())
        watches.forEach { w ->
            runCatching { w.sendPPMessage(DataLoggingOutgoingPacket.SetSendEnabled(enabled)) }
                .onSuccess { if (pausedFor != null) requestDatalogBacklog(w) }
                .onFailure { log.warn { "Datalog SetSendEnabled($enabled) to ${w.displayName()} failed: ${it.message}" } }
        }
        val previous = datalogSendState
        datalogSendState = enabled
        // INFO for a real pause or resume: any change while the option is on, and the resume that follows
        // turning it off while the watch was paused. The plain "enabled" of every fresh connect stays DEBUG.
        if (previous != enabled && (config.powerPauseDatalogScreenOff || previous == false)) {
            val backlog = pausedFor?.let { "; asking for the backlog (held ${it.inWholeMinutes} min)" } ?: ""
            log.info { "Watch datalog sends ${if (enabled) "resumed" else "paused"} ($why)$backlog" }
        } else {
            log.debug { "Watch datalog sends ${if (enabled) "enabled" else "disabled"} ($why)" }
        }
    }

    /** Ask [w] to send its spooled datalog now (health-sync request: PebbleOS sends every datalog session,
     *  not only health). Launched, not awaited: the request waits up to 10 s for the watch's ACK. Counts as
     *  the last health request, so a fresh connect right after doesn't send another. */
    private fun requestDatalogBacklog(w: ConnectedPebbleDevice) {
        lastHealthRequestMs = System.currentTimeMillis()
        scope.launch {
            runCatching { w.requestHealthData(fullSync = false) }
                .onSuccess { acked -> log.debug { "Datalog backlog request to ${w.displayName()}: ${if (acked) "acknowledged" else "no answer"}" } }
                .onFailure { log.warn { "Datalog backlog request to ${w.displayName()} failed: ${it.message}" } }
        }
    }

    /** The connected watch's firmware; null when none is connected or before the watches are loaded. */
    private fun connectedFirmware(): FirmwareVersion? =
        libPebble.watchesIfLoaded()?.filterIsInstance<ConnectedPebbleDevice>()?.firstOrNull()?.watchInfo?.runningFwVersion

    /** The connected watch's firmware, else the one the most recently connected watch ran; null when no watch has
     *  been seen. What the watch-pref gates and the weather unit rule judge by while the watch is away. Null too
     *  before the watches are loaded: the Quiet Time link pause decides once before `libPebble.init()`, and with
     *  no firmware known it reads the stored Quiet Time slots, as a watch that wrote them runs firmware with them. */
    private fun lastKnownFirmware(): FirmwareVersion? {
        val watches = libPebble.watchesIfLoaded() ?: return null
        return watches.filterIsInstance<ConnectedPebbleDevice>().firstOrNull()?.watchInfo?.runningFwVersion
            ?: watches.filterIsInstance<KnownPebbleDevice>().maxByOrNull { it.lastConnected }
                ?.let { WatchPrefsControl.firmwareOf(it.runningFwVersion) }
    }

    private fun startWatchPrefsSync() {
        // Always build the control (the `settings` / `settings set` CLI works even with nothing in the config).
        val control = WatchPrefsControl(
            libPebble = libPebble,
            resolveAppUuid = { q -> resolve(libPebble, q).map { it.properties.id }.distinct().singleOrNull() },
            appName = { uuid -> allApps(libPebble).firstOrNull { it.properties.id == uuid }?.properties?.title },
            syncPinnedPref = ::syncPinnedWatchPref,
            connectedFirmware = ::connectedFirmware,
            connectedWatchType = {
                libPebble.watchesNow().filterIsInstance<ConnectedPebbleDevice>().firstOrNull()?.watchInfo?.platform?.watchType
            },
            lastKnownFirmware = ::lastKnownFirmware,
            connectedCapabilities = {
                libPebble.watchesNow().filterIsInstance<ConnectedPebbleDevice>().firstOrNull()?.watchInfo?.capabilities
            },
            lastKnownCapabilities = {
                val watches = libPebble.watchesNow()
                watches.filterIsInstance<ConnectedPebbleDevice>().firstOrNull()?.watchInfo?.capabilities
                    ?: watches.filterIsInstance<KnownPebbleDevice>().maxByOrNull { it.lastConnected }?.capabilities
            },
            lastKnownWatchType = {
                val watches = libPebble.watchesNow()
                watches.filterIsInstance<ConnectedPebbleDevice>().firstOrNull()?.watchInfo?.platform?.watchType
                    ?: watches.filterIsInstance<KnownPebbleDevice>().maxByOrNull { it.lastConnected }?.watchType?.watchType
            },
            hostOwned = { prefs ->
                buildMap {
                    if (weatherSyncRef.get()?.setsBacklightTimes(prefs) == true) {
                        WatchPrefText.SUN_TIMES.forEach { put(it, WatchPrefsControl.FROM_WEATHER) }
                    }
                    if (configStore.current().appearanceFollowDesktop) put(EnumWatchPref.DarkMode.id, WatchPrefsControl.FROM_DESKTOP)
                }
            },
        )
        watchPrefsControlRef.set(control)
        log.info {
            if (config.watchPrefs.isEmpty()) "No watch.* prefs configured (set them in stoandl.conf or via 'stoandl settings set')"
            else "Watch prefs: ${config.watchPrefs.size} configured (${config.watchPrefs.keys}), applied on connect"
        }
        // Config is authoritative: re-apply the listed prefs on every connect so they win over any
        // on-watch change (most have no on-watch UI anyway). The hook is registered unconditionally and
        // the map read inside it — an empty-at-startup early return meant adding the FIRST watch.* key
        // never took effect until a restart.
        onFreshConnect {
            val prefs = config.watchPrefs
            if (prefs.isNotEmpty()) control.applyConfigured(prefs)
        }
    }

    /**
     * Rewrite an **already-pinned** `watch.<id>` line in `stoandl.conf` after a `SetWatchPref`, so the
     * two stores stop disagreeing. `config.watchPrefs` is re-applied authoritatively on every fresh
     * connect, so a pinned pref used to silently revert a GUI/CLI change at the next reconnect.
     *
     * Deliberately a no-op for a pref that is NOT already pinned: writing every pref the user touches
     * would turn `watch.*` from an opt-in pin list into a full mirror of the watch's settings. Read and
     * write happen under the shared conf lock so a concurrent `SetConfig` can't interleave.
     */
    private fun syncPinnedWatchPref(id: String, raw: String) {
        try {
            val written = ConfFile.withLock {
                if (configStore.current().watchPrefs[id] == null) return@withLock false
                ConfFile.upsert(StoandlConfig.configFile(), mapOf("watch.$id" to raw))
                log.info { "Updated pinned watch.$id = $raw in stoandl.conf to match" }
                true
            }
            if (written) reloadConfig()
        } catch (e: Exception) {
            // Never fail the pref write over this — the pref itself already applied.
            log.warn { "Couldn't update pinned watch.$id in stoandl.conf: ${e.message}" }
        }
    }

    /** Mirror desktop Do Not Disturb ↔ watch Quiet Time (manual). Off unless `dnd.sync` is set; the
     *  GNOME/KDE host backend is auto-detected. The actual sync (and its loop avoidance) lives in
     *  [DndSync]; setWatchPref persists, so a host→watch change applied while disconnected still syncs
     *  on the next connect. */
    /** (Re)start or stop DND ↔ Quiet Time mirroring against the current `dnd.sync` mode. Idempotent:
     *  stops any running instance (cancelling its collector + closing the host backend), then starts a
     *  fresh one for the new mode. Called at boot and on SetSyncEnabled("dnd")/SetConfig("dnd.sync"). */
    private fun applyDnd() {
        dndSync?.stop()
        dndSync = null
        if (config.dndSync == StoandlConfig.DndSyncMode.OFF) {
            log.info { "DND ↔ Quiet Time sync disabled (dnd.sync=off)" }
            return
        }
        if (config.watchPrefs.containsKey(BoolWatchPref.QuietTimeManuallyEnabled.id)) {
            log.warn {
                "dnd.sync is on but watch.${BoolWatchPref.QuietTimeManuallyEnabled.id} is also configured — " +
                    "the configured value is re-applied on every connect and will fight DND sync; remove one"
            }
        }
        val backend = detectHostDnd(scope)
        if (backend == null) {
            log.warn {
                "dnd.sync=${config.dndSync.name.lowercase()} but no host DND backend detected " +
                    "(need GNOME's notification GSettings or a KDE/Plasma notification server) — disabled"
            }
            return
        }
        log.info { "DND ↔ Quiet Time sync on (mode=${config.dndSync.name.lowercase()}, host=${backend.name})" }
        dndSync = DndSync(libPebble, scope, config.dndSync, backend).also { it.start() }
    }

    /** (Re)start or stop following the desktop's light/dark style on the watch's Dark Mode
     *  (`appearance.follow_desktop`, [AppearanceSync]). Stops any running follower first, so turning it on pushes
     *  the desktop's value once; turning it off leaves the watch as it is. Called at boot and when the key changes. */
    private fun applyAppearance() {
        appearanceSync?.stop()
        appearanceSync = null
        if (!config.appearanceFollowDesktop) {
            log.debug { "Desktop appearance → watch Dark Mode off (appearance.follow_desktop=false)" }
            return
        }
        if (config.watchPrefs.containsKey(EnumWatchPref.DarkMode.id)) {
            log.warn {
                "appearance.follow_desktop is on, so the pinned watch.${EnumWatchPref.DarkMode.id} is not applied; remove one"
            }
        }
        log.info { "Desktop appearance → watch Dark Mode on (appearance.follow_desktop)" }
        appearanceSync = AppearanceSync(libPebble, scope, PortalDesktopAppearance(), ::connectedFirmware).also { it.start() }
    }

    /** (Re)start or stop following KClock ([KClockMonitor]) for `alarms.alerts` and `alarms.pin`; what is off is
     *  cleared from the watch. Called at boot and when either changes. */
    private fun applyAlarms() {
        log.info { "KClock: alarm and timer alerts ${if (config.alarmsAlerts) "on" else "off"}, next-alarm pin ${if (config.alarmsPin) "on" else "off"}" }
        kclock.apply(config.alarmsAlerts, config.alarmsPin)
    }

    /** Proactively check for newer firmware on each watch connect (throttled to once a day) and, when
     *  found, push a watch notification with an "Update" button, or with firmware.auto_update install it
     *  ([FirmwareControl.autoUpdateOrNotify]). The source is picked per watch (GitHub for Core devices,
     *  cohorts.rebble.io for classic), so this runs when *either* firmware.github or firmware.cohorts is
     *  on, plus firmware.notify or firmware.auto_update (opt-in egress). The local `firmware <file.pbz>`
     *  sideload and the `firmware check`/`update` CLI commands work regardless of this. */
    private fun startFirmwareNotifier() {
        val dailyMs = 1.days.inWholeMilliseconds
        // Always armed; whether it actually checks is gated live on (a source enabled) && (firmware.notify ||
        // firmware.auto_update), so toggling either takes effect without a restart. autoUpdateOrNotify()
        // self-throttles to once a day outside an install window.
        fun shouldRun() = (config.firmwareGithub || config.firmwareCohorts) && (config.firmwareNotify || config.firmwareAutoUpdate)
        log.info {
            when {
                !shouldRun() -> "Firmware update checks off (needs firmware.github or firmware.cohorts, plus firmware.notify or firmware.auto_update)"
                config.firmwareAutoUpdate -> "Firmware updates install automatically " +
                    if (config.firmwareAutoUpdateWindow.isEmpty()) "(check on connect)" else "between ${config.firmwareAutoUpdateWindow}"
                else -> "Firmware update notifications on (check on connect, at most once/day)"
            }
        }
        // Check on each fresh connect…
        onFreshConnect { if (shouldRun()) scope.launch { firmwareControl.autoUpdateOrNotify(dailyMs) } }
        // …and re-check daily while a watch stays connected (wall-clock: on a phone suspended most of the
        // day a monotonic delay would stretch "daily" to about a week). With an install window it runs
        // once each time the window opens instead (the check cache still bounds the lookups); a change of
        // either auto-update key re-plans the wait.
        scope.launch {
            firmwareCheckLoop(
                config = configStore.updates,
                intervalMs = dailyMs,
                nowMs = System::currentTimeMillis,
                waitUntil = { deadlineMs -> delayUntilWallClock(deadlineMs, wakeups()) },
            ) {
                if (shouldRun() && libPebble.watchesNow().any { it is ConnectedPebbleDevice }) {
                    firmwareControl.autoUpdateOrNotify(dailyMs)
                }
            }
        }
    }

    /** `language.auto_update` ([LanguageAutoUpdate]): always armed, gated live on it and `language.download`, so
     *  turning it on needs no restart (a connected watch is checked then, once 3 minutes past its connect). */
    private fun startLanguageAutoUpdate() {
        log.info {
            if (config.languageAutoUpdate && config.languageDownload) "Language packs update automatically (3 min after a connect, then daily)"
            else "Language pack auto-update off (needs language.auto_update and language.download)"
        }
        LanguageAutoUpdate(libPebble.watches, languageControl, configStore.updates, ::wakeups, notifyDesktop = { summary, body ->
            sendDesktopNotification(summary, body, STOANDL_DESKTOP_ONLY_APP)
        }).start(scope)
    }

    /**
     * The app store (`store/`, gated live by `store.enabled` and `store.sources`): one transport and memory
     * caches for its answers and pictures; installs run as the sideload watch task and become real locker
     * entries through the fork's `installStoreApp`, so the locker entry is the only record of an app's store.
     */
    private fun buildStoreService(jvm: JvmLibPebble): StoreService {
        val transport = StoreHttp()
        val catalog = StoreCatalog(transport, scope)
        val install = StoreInstall(
            config = { configStore.current() },
            catalog = catalog,
            transport = transport,
            watch = {
                libPebbleRef.connectedDevice<CommonConnectedDevice>()?.let { InstallTarget(it.watchInfo.platform.watchType, it.displayName()) }
            },
            installed = ::installedByUuid,
            installer = { entry, pbw, load -> jvm.installStoreApp(entry, Path(pbw.absolutePath), load) },
            iconNote = { file -> oversizedIconNoteFor(libPebbleRef, file) },
            progress = { text -> watchTasks.progress(WatchTasks.Kind.SIDELOAD, text) },
        )
        return StoreService(
            config = { configStore.current() },
            catalog = catalog,
            images = StoreImages(transport, scope),
            install = install,
            watchTasks = watchTasks,
            board = ::storeBoard,
            watchConnected = { libPebbleRef.connectedDevice<CommonConnectedDevice>() != null },
            installed = ::installedByUuid,
            scope = scope,
        )
    }

    /** The locker as the store sees it: each installed app's uuid (lowercase) to where it came from. */
    private suspend fun installedByUuid(): Map<String, InstalledApp> {
        val lp = libPebbleRef.get() ?: return emptyMap()
        return lockerApps(lp).mapNotNull { app -> installedFrom(app)?.let { app.properties.id.toString() to it } }.toMap()
    }

    /** The watch the store searches for: the connected one, else the one connected last; null for none. */
    private fun storeBoard(): WatchType? {
        libPebbleRef.connectedDevice<CommonConnectedDevice>()?.let { return it.watchInfo.platform.watchType }
        return libPebble.watchesIfLoaded()?.filterIsInstance<KnownPebbleDevice>()
            ?.maxByOrNull { it.lastConnected }?.watchType?.watchType
    }

    /** `store.check_updates` ([StoreUpdateChecker]): always armed, gated live on it, `store.enabled` and
     *  `store.sources`. The notice goes to the watch and the desktop (not bridged), each with Update. */
    private fun startStoreUpdateCheck() {
        log.info {
            if (StoreUpdateChecker.enabled(config)) "App update check daily (store.check_updates)"
            else "App update check off (needs store.enabled, store.sources and store.check_updates)"
        }
        StoreUpdateChecker(
            config = configStore.updates,
            wakeups = ::wakeups,
            check = storeService::checkUpdates,
            notify = { title, body, onUpdate ->
                runCatching { sendWatchNotice(libPebble, config.notificationAppName, scope, title, body, "Update" to { onUpdate() }, "Updating…") }
                    .onFailure { log.warn(it) { "App update watch notice failed" } }
                // The body is markup to the notification server, and the titles are the store's.
                sendActionableNotification(title, escapeMarkup("$body. Choose Update to install, or run: stoandl store updates --install"), "Update") { onUpdate() }
            },
            install = storeService::install,
            failed = { why -> sendDesktopNotification("Couldn't start the app updates", escapeMarkup(why), STOANDL_DESKTOP_ONLY_APP) },
        ).start(scope)
    }

    /** Auto-start the developer connection (LAN server, port 9000) on a fresh watch connect when
     *  `developer.autostart` is on. Once started, libpebble3 re-arms it on every reconnect by itself (an
     *  in-memory resumer), so this matters for the first connect after a daemon start; on the later ones
     *  [DeveloperControl.start] finds it running and leaves it alone. Off by default — the server is an
     *  unauthenticated LAN listener (see [DeveloperControl]). */
    private fun startDeveloperAutostart() {
        log.info {
            if (config.developerAutostart) "Developer connection autostart on (LAN server :9000 from the first watch connect)"
            else "Developer connection autostart off (developer.autostart=false)"
        }
        // The hook is always registered and the switch checked INSIDE it (like the firmware notifier
        // above), so toggling developer.autostart applies from the next connect either way. Gating the
        // registration instead made "on" need a restart and left "off" still auto-starting.
        onFreshConnect { if (config.developerAutostart) scope.launch { developerControl.start() } }
    }

    /**
     * Health/activity sync + export. The watch only sends health data when asked (nothing in
     * libpebble3 requests it automatically), so when `health.sync` is on we fire
     * [LibPebble.requestHealthData] on each fresh connect — incremental, since it asks for data newer
     * than the latest row already stored (the first run, with an empty DB, is therefore a full pull).
     * The data is ingested into the shared DB by libpebble3's HealthDataProcessor; when `health.export`
     * is on, [HealthExporter] projects it to NDJSON whenever new data lands.
     */
    /** (Re)start or stop health export + the on-connect data request against the current config.
     *  Idempotent: stops the running exporter and cancels the on-connect collector first, then rebuilds
     *  per `health.export` / `health.sync`. Called at boot and on SetSyncEnabled("health")/SetConfig. */
    private fun applyHealth() {
        healthExporterRef.getAndSet(null)?.stop()
        if (config.healthExport) {
            HealthExporter(
                libPebble = libPebble,
                parentScope = scope,
                exportDays = config.healthExportDays,
                exportSamples = config.healthExportSamples,
            ).also { healthExporterRef.set(it); it.start() }
        } else {
            log.info { "Health export disabled (health.export=false)" }
        }
        healthRequestJob?.cancel()
        healthRequestJob = null
        if (!config.healthSync) {
            log.info { "Health sync on connect disabled (health.sync=false)" }
            return
        }
        log.info { "Health sync on (request steps/sleep/HR/workouts from the watch on each connect)" }
        healthRequestJob = onFreshConnect {
            // A reconnect after a short drop doesn't need another request (see HEALTH_RECONNECT_MIN_AGE).
            val now = System.currentTimeMillis()
            if (now - lastHealthRequestMs < HEALTH_RECONNECT_MIN_AGE.inWholeMilliseconds) {
                log.info { "Health: last request ${(now - lastHealthRequestMs) / 60_000} min ago — not re-requesting on this connect" }
            } else {
                lastHealthRequestMs = now
                libPebble.requestHealthData(fullSync = false)
            }
        }
    }

    /** (Re)start or stop battery-insights capture against the current config. Idempotent: rebuilds the
     *  GATT-level fallback collector and (re)installs the heartbeat store. Called at boot and on
     *  SetConfig("battery.*"). The heartbeat store is fed live from [StoandlWebServices] via
     *  [heartbeatStoreRef] — nulling the ref stops decoding without touching the WebServices binding. */
    private fun applyBattery() {
        batteryStoreRef.getAndSet(null)?.stop()
        if (config.batteryHistory) {
            BatteryStore(libPebble, scope, config.batteryRetentionDays)
                .also { batteryStoreRef.set(it); it.start() }
        } else {
            log.info { "Battery level history disabled (battery.history=false)" }
        }
        if (config.batteryHeartbeat) {
            // Rebuild so a changed retention window takes effect; the store is passive (no scope).
            HeartbeatStore(config.batteryRetentionDays).also { heartbeatStoreRef.set(it); it.start() }
        } else {
            heartbeatStoreRef.set(null)
            log.info { "Battery analytics-heartbeat capture disabled (battery.heartbeat=false)" }
        }
    }

    /** Re-publish music now-playing after a music.* change (the bridge reads music.enabled/volume live;
     *  this nudges it so a just-flipped enable/disable takes effect at once rather than at the next track). */
    private fun applyMusic() {
        mprisMusicControl?.onConfigChanged()
        log.info {
            if (config.musicControl) "Music control on (MPRIS → watch; volume: ${config.musicVolume.name.lowercase()})"
            else "Music control off (music.enabled=false)"
        }
    }

    /** Re-evaluate calendar sync after a calendar.* change: the reader gates on calendar.enabled live, so
     *  requesting a refresh makes PhoneCalendarSyncer drop (disabled) or repopulate (enabled) the pins. */
    private fun applyCalendar() {
        val cal = calendarSyncRef.get()
        if (cal == null) { log.info { "Calendar sync unavailable (no calendar source configured)" }; return }
        cal.requestRefresh()
        log.info { if (config.calendarEnabled) "Calendar sync on (refresh requested)" else "Calendar sync off (pins being removed)" }
    }

    /**
     * `plugins.preferred` → libpebble3's preferred source plugins, only where they differ (libpebble3 writes its Java
     * Preferences on every set, and stoandl.conf's copy is the one that counts): at start and on every config apply.
     * A new choice for `weather/location` refreshes the weather at once, since it changes where it comes from.
     */
    private fun applyPreferredSources() {
        val wanted = configStore.current().pluginsPreferred
        val changed = projectPreferredSources(wanted, libPebble.preferredSourcePlugins.value, libPebble::setPreferredSourcePlugin)
        if (changed.isEmpty()) return
        val names = libPebble.getAllPlugins().associate { it.pluginUuid to it.name }
        changed.forEach { source ->
            log.info { "Preferred plugin for $source: ${wanted[source]?.let { names[it] ?: "$it (not installed)" } ?: "automatic"}" }
        }
        if (PreferredSources.WEATHER in changed) weatherSyncRef.get()?.let { ws ->
            scope.launch { runCatching { ws.syncNow() }.onFailure { log.warn { "Weather sync after a provider change failed: ${it.message}" } } }
        }
    }

    /** Re-apply a sync service against the (just-reloaded) config — the live half of SetSyncEnabled/SetConfig. */
    private fun reconcile(service: String) {
        // Fields libpebble3 reads live (the calendar and plugin knobs) follow stoandl.conf at once. Written only
        // on a change: libpebble3 persists every update.
        libPebbleConfigOf(configStore.current()).let { if (it != libPebble.config.value) libPebble.updateConfig(it) }
        applyPreferredSources()
        when (service) {
            "weather" -> applyWeather()
            "calendar" -> applyCalendar()
            "music" -> applyMusic()
            "health" -> applyHealth()
            "battery" -> applyBattery()
            "dnd" -> applyDnd()
            "appearance" -> applyAppearance()
            "alarms" -> applyAlarms()
            "notifications" -> log.info { "Notification forwarding ${if (config.notificationForward) "on" else "paused"}" }
            // Only the pinned libpebble3 config changed (re-projected above), which libpebble3 reads live;
            // reloadConfig has logged the key.
            "libpebble" -> {}
            "plugins" -> log.info { "Plugins ${if (config.pluginsEnabled) "on (permission policy ${config.pluginsPermissionPolicy.name.lowercase()})" else "off"}" }
            "apps" -> log.info { "Watchfaces ${if (config.appsOrderFacesByLastUsed) "move to the top when activated" else "keep their order"}" }
            // The pbw download gate (pbwDownloadHosts) was re-projected above; the caches go with a store.
            "store" -> storeService.configChanged(configStore.current())
            "images" -> if (!config.notificationImages) {
                notificationImages.purge()
                log.info { "Notification pictures off; stored pictures deleted" }
            }
        }
    }

    private fun buildSyncStatus(): List<String> {
        val cfg = configStore.current()
        fun row(service: String, available: Boolean, enabled: Boolean, lastSync: String) =
            "$service\t${if (enabled) "enabled" else "disabled"}\t${if (available) "available" else "unavailable"}\t" +
                "$lastSync\t${SYNC_SERVICE_KEYS.getValue(service)}"
        // Discrete syncers report a real relative age ("just now"/"5 min ago"/"never"); continuous ones
        // (notifications/music/dnd) report live/mode since they don't sync on a schedule.
        fun synced(service: String): String = relAge(lastSyncAt[service] ?: 0L)
        val weatherAvail = cfg.weatherLocations.isNotEmpty() || cfg.weatherGps ||
            cfg.weatherLocationSource != WeatherLocationSource.MANUAL
        val weatherOn = cfg.weatherEnabled && weatherSyncRef.get() != null
        // "Available" = at least one source is configured (mirrors weatherAvail). The reader is always
        // bound now, so we can't infer availability from its presence.
        val calAvail = cfg.calendarIcsPaths.isNotEmpty() || cfg.calendarDiscover ||
            cfg.calendarIcalUrls.isNotEmpty() || cfg.calendarCalDav.isNotEmpty()
        val calOn = cfg.calendarEnabled && calAvail
        // dnd reports its real running state (like weather/calendar): a non-off mode that failed to start
        // (no GNOME/KDE host DND backend — e.g. a headless host) is reported unavailable/"no backend", not
        // live, so the GUI doesn't show a toggle that isn't actually doing anything.
        val dndConfigured = cfg.dndSync != StoandlConfig.DndSyncMode.OFF
        val dndRunning = dndSync != null
        return listOf(
            row("notifications", available = true, enabled = cfg.notificationForward, lastSync = if (cfg.notificationForward) "live" else "off"),
            row("weather", available = weatherAvail, enabled = weatherOn, lastSync = if (!weatherAvail) "no source" else if (weatherOn) synced("weather") else "off"),
            row("calendar", available = calAvail, enabled = calOn, lastSync = if (!calAvail) "no source" else if (calOn) synced("calendar") else "off"),
            row("music", available = true, enabled = cfg.musicControl, lastSync = if (cfg.musicControl) "live" else "off"),
            row("health", available = true, enabled = cfg.healthSync, lastSync = if (cfg.healthSync) synced("health") else "off"),
            row("dnd", available = dndRunning || !dndConfigured, enabled = dndConfigured && dndRunning,
                lastSync = if (dndRunning) cfg.dndSync.name.lowercase() else if (dndConfigured) "no backend" else "off"),
        )
    }

    /** `SetSyncEnabled`: an alias that writes the service's master key ([SYNC_SERVICE_KEYS]) through
     *  [persistConfig]. dnd's key is four-way, so a switch can't say which direction it means. */
    private fun setSyncEnabledLive(service: String, enabled: Boolean): String {
        val key = SYNC_SERVICE_KEYS[service] ?: return "notfound:no sync service '$service'"
        if (service == "dnd") return "error:use dnd.sync (off|to_watch|to_host|both)"
        val result = persistConfig(key, enabled.toString())
        return if (result.startsWith("ok:")) "ok:$service ${if (enabled) "enabled" else "disabled"}" else result
    }

    /**
     * The single write path for a `stoandl.conf` key (`SetConfig`, the `SetSyncEnabled` alias and the
     * daemon's own writes): validate + persist via [applyGuiConfig] (a secret goes to the secret store,
     * and announces itself), then [reloadConfig] applies the change like any other edit of the file.
     * Refuses anything outside the schema, so a typo is reported rather than silently written.
     */
    private fun persistConfig(key: String, value: String): String {
        val field = guiConfigField(key) ?: return "notfound:no config key '$key'"
        if (field.type == "secret") {
            return persistSecret(field, value).also { r ->
                if (r.startsWith("ok:")) emit(StoandlControl.ConfigChanged(STOANDL_OBJECT_PATH, key))
            }
        }
        return applyGuiConfig(key, value, StoandlConfig.configFile()).also { r ->
            if (r.startsWith("ok:")) reloadConfig()
        }
    }

    /**
     * Re-read `stoandl.conf` and apply what changed since it last applied the file ([appliedConfig]) —
     * after the daemon's own writes ([persistConfig], calendar sources, a pinned watch pref) and after any
     * other edit of the file (QOL-D8: a text editor, `restore`, another process), which [startConfigReload]
     * follows. Serialised, so the write path and the file watch that sees the same write apply it once:
     * whichever comes second finds nothing changed.
     *
     * Each changed schema key is logged and announced with `ConfigChanged`; a LIVE one re-reconciles its
     * subsystem (each once), a RESTART one is only logged, since its value was captured at startup.
     */
    private fun reloadConfig() = synchronized(configReloadLock) {
        val before = appliedConfig
        val after = configStore.reload()
        appliedConfig = after
        val changed = changedConfigFields(before, after)
        val services = linkedSetOf<String>()
        for (field in changed) {
            log.info { "Config ${field.key}: '${field.value(before)}' → '${field.value(after)}'" }
            if (field.apply == ConfigApply.RESTART) {
                log.info { "Config ${field.key} applies after stoandl restarts" }
            } else {
                serviceForConfigKey(field.key)?.let(services::add)
            }
        }
        // Calendar sources aren't schema rows (CalendarSources edits them), but the reader only re-reads
        // them on a refresh.
        if (before.calendarCalDav != after.calendarCalDav || before.calendarIcalUrls != after.calendarIcalUrls ||
            before.calendarIcsPaths != after.calendarIcsPaths) services += "calendar"
        services.forEach(::reconcile)
        changed.forEach { emit(StoandlControl.ConfigChanged(STOANDL_OBJECT_PATH, it.key)) }
    }

    private val configReloadLock = Any()

    /** QOL-D8: apply hand edits of `stoandl.conf` without a restart (see [reloadConfig]). A reload that
     *  fails (a subsystem's reconcile throwing) is logged and the watch goes on: it must not end the
     *  collector, or every later edit would be ignored until a restart. */
    private fun startConfigReload() {
        fileEdits(StoandlConfig.configFile())
            .onEach {
                try {
                    reloadConfig()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log.warn(e) { "Applying the edit of stoandl.conf failed; later edits still apply" }
                }
            }
            .launchIn(scope)
    }

    /**
     * `Restart()`: restart the daemon through its service manager, so the GUI can apply the restart-only
     * keys (it can't run `systemctl` from a Flatpak). Under systemd (`INVOCATION_ID` is set, and this process
     * is the main process of its unit, a `.service`) the user manager's `ResetFailedUnit` comes first, so
     * `StartLimitBurst` can't leave a GUI-requested restart stopped, then `RestartUnit(<own unit>, "replace")`
     * — a moment after this returns, so the caller gets the reply before the manager stops this process. Refused while a pairing window or a watch update
     * is running, since the restart would break it off.
     */
    private fun restartDaemon(): String {
        when {
            pairingGate.isOpen() -> return "busy:a pairing window is open"
            watchUpdateRunning() -> return "busy:a firmware or language update is running"
        }
        if (System.getenv("INVOCATION_ID").isNullOrEmpty()) {
            return if (System.getenv("RC_SVCNAME") != null || File("/run/openrc").isDirectory) {
                "error:restart with rc-service stoandl restart"
            } else {
                "error:stoandl isn't running as a service; stop it and start it again"
            }
        }
        return try {
            val manager = serviceConn.getRemoteObject(SYSTEMD_BUS_NAME, SYSTEMD_OBJECT_PATH, SystemdManager::class.java)
            val pid = ProcessHandle.current().pid()
            val unitProps = serviceConn.getRemoteObject(
                SYSTEMD_BUS_NAME, manager.GetUnitByPID(UInt32(pid)).path, Properties::class.java,
            )
            val unit = unwrapVariant(unitProps.Get<Any>("org.freedesktop.systemd1.Unit", "Id")) as String
            // INVOCATION_ID leaks into children, so stoandl started from a terminal or `gradlew run` under
            // some other unit sees it too: restart only a service whose main process is this one, never
            // the terminal's scope or service.
            val mainPid = if (unit.endsWith(".service")) {
                (unwrapVariant(unitProps.Get<Any>("org.freedesktop.systemd1.Service", "MainPID")) as? Number)?.toLong()
            } else null
            if (mainPid != pid) {
                log.warn { "Restart: stoandl (pid $pid) isn't the main process of $unit (main pid $mainPid)" }
                return "error:stoandl isn't running as its own service (it is in $unit); stop it and start it again"
            }
            scope.launch {
                delay(RESTART_REPLY_GRACE_MS)
                log.info { "Restarting $unit as requested over D-Bus" }
                try {
                    runCatching { manager.ResetFailedUnit(unit) }
                    manager.RestartUnit(unit, "replace")
                } catch (e: Exception) {
                    log.warn { "Restarting $unit failed: ${e.message}" }
                }
            }
            "ok:restarting $unit"
        } catch (e: Exception) {
            log.warn { "Restart: couldn't find stoandl's own systemd unit: ${e.message}" }
            "error:couldn't ask systemd to restart stoandl (${e.message}); use systemctl --user restart stoandl"
        }
    }

    /** A `secret` key goes to the secret store, never stoandl.conf; empty removes it. */
    private fun persistSecret(field: ConfigField, value: String): String {
        val v = when (val p = field.parse(value)) {
            is ConfigParse.Ok -> p.token
            is ConfigParse.Err -> return "error:${p.message}"
        }
        return try {
            if (v.isEmpty()) {
                secretStore.remove(field.secretRef)
                log.info { "Config ${field.key}: removed" }
                "ok:${field.key} removed"
            } else {
                val backend = secretStore.put(field.secretRef, v)
                log.info { "Config ${field.key}: stored (${backend.name.lowercase()})" }
                "ok:${field.key} stored"
            }
        } catch (e: Exception) {
            log.warn(e) { "Storing ${field.key} failed" }
            "error:${e.message ?: "couldn't store ${field.key}"}"
        }
    }

    // City search for weather.locations; its own HTTP client, built on the first search.
    private val weatherPlaces by lazy {
        WeatherPlaces(OpenMeteoNow(stoandlHttpClient()), configStore::current) { persistConfig("weather.locations", it) }
    }

    /** The live actuation behind the GUI Sync/Settings screens, delegated to by [StoandlControlImpl]. */
    private val syncControl = object : SyncControl {
        override fun status(): List<String> = buildSyncStatus()
        override fun setEnabled(service: String, enabled: Boolean): String = setSyncEnabledLive(service, enabled)
        override fun getConfig(): List<String> = GUI_CONFIG_FIELDS.map { f ->
            val v = if (f.type == "secret") (if (runCatching { secretStore.get(f.secretRef) }.getOrNull() != null) "set" else "")
                else f.value(configStore.current())
            "${f.key}\t$v"
        }
        override fun setConfig(key: String, value: String): String = persistConfig(key, value)
        override fun restart(): String = restartDaemon()
        override fun searchWeatherPlace(query: String): String = runBlocking { weatherPlaces.search(query) }
        override fun addWeatherLocation(name: String, latitude: Double, longitude: Double): String =
            weatherPlaces.add(name, latitude, longitude)
        override fun listCalendarSources(): List<String> = CalendarSources.list(configStore.current(), calendarHealth)
        override fun addCalendarSource(type: String, url: String, username: String, password: String): String =
            crudCalendarSource { CalendarSources.add(type, url, username, password, configStore, StoandlConfig.configFile(), secretStore) }
        override fun updateCalendarSource(id: String, url: String, username: String, password: String): String =
            crudCalendarSource { CalendarSources.update(id, url, username, password, configStore, StoandlConfig.configFile(), secretStore) }
        override fun removeCalendarSource(id: String): String =
            crudCalendarSource { CalendarSources.remove(id, configStore, StoandlConfig.configFile(), secretStore) }
        override fun addTodo(title: String, due: String, note: String): String =
            when (val r = runBlocking { this@PebbleIntegration.addTodo(title, due, note) }) {
                TodoWriter.Result.Saved -> "ok:saved"
                is TodoWriter.Result.Queued -> "ok:queued\t${r.problem}"
                TodoWriter.Result.Off -> "error:No to-do list chosen (calendar.todos)"
                is TodoWriter.Result.Failed -> "error:${r.message}"
            }
        override fun pendingTodos(): List<String> = todoWriter.pending().map { "${it.title}\t${it.target}\t${it.lastError}" }
    }

    /** Run a [CalendarSources] CRUD op (it persists under the conf lock), then apply it through
     *  [reloadConfig] like any other edit of the file, so the change reaches the watch with no restart: the
     *  changed sources request a refresh (new account's calendars appear / removed account's pins drop
     *  within ~5 s). */
    private fun crudCalendarSource(op: () -> String): String {
        val result = try {
            op()
        } catch (e: Exception) {
            log.warn(e) { "Calendar source CRUD failed" }
            "error:${e.message ?: "failed to update calendar sources"}"
        }
        if (result.startsWith("ok:")) reloadConfig()
        return result
    }

    private fun registerControlService() {
        try {
            // Exported through timeSlowCalls, which logs any method that takes SLOW_DBUS_CALL_MS or longer.
            val control = StoandlControlImpl(libPebbleRef, callArbiter, weatherSyncRef, watchPrefsControlRef, calendarSyncRef, firmwareControl, languageControl, screenshotControl, logsControl, watchTasks, debugControl, developerControl, notificationAppsControl, globalMute, chatMutes, healthExporterRef, batteryStoreRef, heartbeatStoreRef, extensionManager, scope, pairingGate, pairingState, pairingConfirmation, requireConfirm, pairingResult, bondCache, syncControl, notificationFilters, watchNotifier, { mprisMusicControl }, ::wakeups, voiceControl, ttsService, pluginControl, vibePatterns, manualDisconnect, { quietTimeLink?.held == true }, ::watchUpdateRunning, chatControl, storeService) { libPebble.bluetoothEnabled.value.enabled() }
            serviceConn.exportObject(STOANDL_OBJECT_PATH, timeSlowCalls(StoandlControl::class.java, control))
            log.info { "D-Bus control service registered at $STOANDL_OBJECT_PATH" }
        } catch (e: Exception) {
            log.warn(e) { "Failed to register D-Bus control service" }
        }
    }

    /**
     * Emit the reactive D-Bus signals (WatchesChanged / FirmwareProgress / LockerChanged) as a layer ON
     * TOP of the poll methods — clients still re-fetch via the matching method (the source of truth) and
     * keep a slow fallback poll, since the daemon isn't D-Bus-activated and a late client can miss a
     * signal. Collectors run on the daemon [scope]; started after [registerControlService] so the object
     * is exported (signals go out on the connection's unique name until the public name is taken). Emits are best-effort. WatchesChanged `drop(1)`s the initial state (the client fetches
     * once on connect, and a missed watch poke is caught by the GUI's 20s watch poll); LockerChanged does
     * NOT drop, because nothing re-polls the locker, so the initial emission is a client's only recovery
     * from having fetched before the locker flow produced anything. FirmwareProgress doesn't drop either —
     * a fresh subscriber wants the current phase (and clients ignore `idle`/`notready`).
     */
    /** Best-effort D-Bus signal. */
    private fun emit(signal: DBusSignal) {
        runCatching { serviceConn.sendMessage(signal) }
            .onFailure { log.debug { "D-Bus signal emit failed: ${it.message}" } }
    }

    @OptIn(FlowPreview::class)
    private fun startSignalEmitters() {

        // WatchesChanged: poke when the watch list's name/state/battery/transport signature changes
        // (the records ListWatches returns, so any GUI-visible change re-fetches), or LinkPause or
        // FindWatchRinging does.
        combine(
            libPebble.watches.map { devices -> devices.joinToString("\n", transform = ::watchRecord) },
            manualDisconnect.paused,
            quietTimeLink?.heldState ?: flowOf(false),
            callArbiter.get()?.shown?.map { it == TEST_CALL } ?: flowOf(false),
        ) { records, manual, quiet, ringing -> listOf(records, manual, quiet, ringing) }
            .distinctUntilChanged()
            .drop(1)
            .onEach { emit(StoandlControl.WatchesChanged(STOANDL_OBJECT_PATH)) }
            .launchIn(scope)

        // FirmwareProgress / LanguageProgress: phase + percent (-1 unless the in-progress phase) + detail,
        // parsed from the single-sourced statusFlow string (already distinctUntilChanged, follows % ticks).
        fun parse(s: String, progressPhase: String): Triple<String, Int, String> {
            val idx = s.indexOf(':')
            val phase = if (idx >= 0) s.substring(0, idx) else s
            val rest = if (idx >= 0) s.substring(idx + 1) else ""
            val percent = if (phase == progressPhase) (rest.toIntOrNull() ?: -1) else -1
            val detail = if (phase == progressPhase) "" else rest
            return Triple(phase, percent, detail)
        }
        firmwareControl.statusFlow()
            .onEach { val (p, pct, d) = parse(it, "inprogress"); emit(StoandlControl.FirmwareProgress(STOANDL_OBJECT_PATH, p, pct, d)) }
            .launchIn(scope)
        languageControl.statusFlow()
            .onEach { val (p, pct, d) = parse(it, "installing"); emit(StoandlControl.LanguageProgress(STOANDL_OBJECT_PATH, p, pct, d)) }
            .launchIn(scope)

        // LockerChanged: poke when apps/faces are added/removed, the active watchface changes or a watchapp is
        // hidden from (or shown in) the watch launcher.
        // NO drop(1) here (unlike WatchesChanged): the public bus name appears at the end of init(), but the
        // locker flow is a Room query that may not have produced anything by then, so a client that
        // re-fetches the instant it sees us appear can still read an empty locker. Dropping the first
        // emission then discards the ONLY poke that would correct that client's empty snapshot, and —
        // unlike the watch list, which the GUI backs with a 20s safety poll — nothing re-fetches the locker
        // on a timer, so an Apps & Faces screen that loaded empty stayed empty until the GUI restarted.
        // distinctUntilChanged() still collapses repeats, so the cost is one extra poke per daemon
        // lifetime and clients treat their own re-fetch as authoritative anyway.
        val hiddenApps = libPebble.getLocker(AppType.Watchapp, null, 1000).map { apps ->
            apps.filter { it is LockerWrapper.NormalApp && it.hiddenInLauncher }.map { it.properties.id.toString() }.sorted()
        }
        combine(libPebble.getAllLockerUuids(), libPebble.activeWatchface, hiddenApps) { uuids, active, hidden ->
            "${uuids.sortedBy { it.toString() }.joinToString(",")}|${active?.properties?.id}|${hidden.joinToString(",")}"
        }
            .distinctUntilChanged()
            .onEach { emit(StoandlControl.LockerChanged(STOANDL_OBJECT_PATH)) }
            .launchIn(scope)

        // CalendarsChanged: poke when a sync adds/drops calendars (after a source CRUD, or a periodic
        // re-read) so the GUI re-fetches exactly when the data is ready — not racing the async sync that
        // follows a CRUD call. The reader emits only on a real set change, so no drop(1) is needed.
        calendarSyncRef.get()?.calendarsChanged
            ?.onEach { emit(StoandlControl.CalendarsChanged(STOANDL_OBJECT_PATH)) }
            ?.launchIn(scope)

        // WatchPrefsChanged: poke when the watch's prefs change, from here or from the wrist. A connect's
        // sync writes ~35 records one by one, so it waits for a quiet 300 ms and pokes once.
        libPebble.watchPrefs
            .distinctUntilChanged()
            .drop(1)
            .debounce(WATCH_PREFS_CHANGED_QUIET)
            .onEach { emit(StoandlControl.WatchPrefsChanged(STOANDL_OBJECT_PATH)) }
            .launchIn(scope)

        // health lastSync: stamp when fresh health data lands (drives GetSyncStatus's health age).
        libPebble.healthDataUpdated
            .onEach { stampSync("health") }
            .launchIn(scope)

        // ExtensionsChanged: the manager pokes us on enable/disable/restart/install/uninstall (incl. CLI).
        extensionManager.onChanged = { emit(StoandlControl.ExtensionsChanged(STOANDL_OBJECT_PATH)) }
        // PluginsChanged / PermissionRequestsChanged: pokes over libpebble3's flows (the registry's built-ins
        // + locker plugins and the preferred plugin per source, PluginList's preferredFor, which a plugins.preferred
        // edit moves; and the pending permission requests).
        combine(
            libPebble.nativePlugins(), libPebble.getAllLockerUuids(), libPebble.config, libPebble.preferredSourcePlugins,
        ) { native, uuids, cfg, preferred ->
            "${cfg.watchConfig.enablePlugins}|${native.size}|${uuids.size}|$preferred"
        }
            .distinctUntilChanged()
            .drop(1)
            .onEach { emit(StoandlControl.PluginsChanged(STOANDL_OBJECT_PATH)) }
            .launchIn(scope)
        // PermPending covers apps that aren't running, the put-off flag, whether the app asked yet and the app's
        // own words (an update rewrites a waiting row's reason or required flag), so watch the undecided rows too.
        combine(
            libPebble.activePermissionRequests().map { reqs -> reqs.map { "${it.appUuid}|${it.permission}" }.sorted() },
            libPebble.appsWithPendingPermissionRequests,
            jvm.appPermissions.allFlow().map { rows ->
                rows.filter { it.granted == null }.map {
                    "${it.appUuid}|${it.permission}|${it.seenAtMs != null}|${it.askedAtMs != null}|${it.reason}|${it.required}"
                }
            },
            libPebble.config.map { it.watchConfig },
        ) { active, apps, undecided, wc -> listOf(active, apps, undecided, wc) }
            .distinctUntilChanged()
            .drop(1)
            .onEach { emit(StoandlControl.PermissionRequestsChanged(STOANDL_OBJECT_PATH)) }
            .launchIn(scope)
        // ExtensionStateChanged: per-extension runtime transitions (ready/exited/quarantined) — the
        // unsolicited crash/quarantine the poke can't catch.
        extensionManager.onExtensionState = { name, state ->
            emit(StoandlControl.ExtensionStateChanged(STOANDL_OBJECT_PATH, name, state))
        }
    }

    private fun startAutoConnect() {
        // Name suffixes we've already reported as "deferred to Classic", so the notice logs once per
        // watch instead of on every watches emission.
        val classicDeferred = ConcurrentHashMap.newKeySet<String>()
        // Unbonded watches already logged as skipped: the watches flow re-emits on every scan result, so
        // someone else's Pebble in range would otherwise log a line per emission at DEBUG. Cleared by a
        // pairing window, after which a still-unbonded watch is worth one more line.
        val unbondedSkipped = ConcurrentHashMap.newKeySet<String>()
        libPebble.watches.onEach { devices ->
            if (pairingGate.isOpen()) unbondedSkipped.clear()
            for (device in devices.filterIsInstance<BleDiscoveredPebbleDevice>()) {
                // Dual-mode pick: if this same watch is reachable over BT Classic (a classic Pebble with
                // the matching name suffix is present, e.g. "Pebble B349" on both), let Classic claim it
                // and skip the BLE bridge. Covers watches whose BLE advert name lacks the "LE" token the
                // scan-record filter keys on.
                val bleSuffix = device.name.substringAfterLast(' ').takeIf { it.isNotBlank() }
                if (bleSuffix != null && devices.any {
                        it.identifier is PebbleBtClassicIdentifier &&
                            it.name.substringAfterLast(' ').equals(bleSuffix, ignoreCase = true)
                    }
                ) {
                    // Say so once per watch: this deferral is only correct while the Classic path is
                    // actually progressing, so if Classic is wedged an otherwise silent log would show
                    // BOTH transports declining to act and no reason for either.
                    if (classicDeferred.add(bleSuffix)) {
                        log.info { "Skipping BLE ${device.identifier}: same watch is on BT Classic — Classic claims it" }
                    }
                    continue
                }
                bleSuffix?.let(classicDeferred::remove)
                val failures = device.connectionFailureInfo
                if (failures != null && failures.times >= MAX_CONNECTION_ATTEMPTS) {
                    log.warn { "Giving up on ${device.identifier} after ${failures.times} attempts (${failures.reason})" }
                    (device.identifier as? PebbleBleIdentifier)?.let { bondCache.remove(it.asString) }
                    watchConnector.requestDisconnection(device.identifier)
                    continue
                }
                // Gate: skip unbonded watches unless a pairing window is open.
                if (!pairingGate.isOpen()) {
                    val bleId = device.identifier as? PebbleBleIdentifier ?: continue
                    val key = bleId.asString
                    val cached = bondCache[key]
                    val bonded = if (cached != null) {
                        cached
                    } else {
                        val result = withContext(Dispatchers.IO) { isBonded(bleId) }
                        bondCache[key] = result
                        result
                    }
                    if (!bonded) {
                        if (unbondedSkipped.add(key)) log.debug { "Skipping $bleId: not bonded, pairing mode inactive" }
                        continue
                    }
                }
                log.info { "Requesting connection to ${device.identifier}" }
                // During a pairing window, emit "Found <name>" the first time we connect to
                // what looks like an unbonded watch (not already in the bond cache as bonded).
                if (pairingGate.isOpen()) {
                    val bleId = device.identifier as? PebbleBleIdentifier
                    val likelyUnbonded = bleId == null || bondCache[bleId.asString] != true
                    if (likelyUnbonded && pairingSearching()) {
                        val label = device.displayName().takeIf { it.isNotBlank() } ?: "watch"
                        pairingState.set("pending:Found $label — pairing...")
                    }
                }
                watchConnector.requestConnection(device.identifier)
            }
        }.launchIn(scope)
    }

    /** Firmware/language activity, so a watch update counts as running across its reboot gap (see
     *  [WATCH_OP_GRACE]): statusFlow emits the live phase right up to the reboot, so the last active-phase
     *  timestamp anchors the grace. */
    private fun trackWatchOps() {
        scope.launch { firmwareControl.statusFlow().collect(::noteWatchOp) }
        scope.launch { languageControl.statusFlow().collect(::noteWatchOp) }
    }

    // Last time a firmware/language op was seen active (ms); see [trackWatchOps] and [watchUpdateRunning].
    @Volatile private var lastWatchOpMs = 0L

    /**
     * Keep the phone awake while a firmware or language pack goes to the watch: a phone that suspends a
     * second after each wake would otherwise move the transfer along only in bursts (it resumes, but takes
     * many times longer). Held from the download to the end of the transfer; the watch's own reboot and
     * install after it don't need the phone. Capped at [TRANSFER_AWAKE_MAX], so a status stuck by a bug
     * can't keep the phone up for good.
     */
    private fun startTransferKeepAwake() {
        fun transferring(status: String) = status.startsWith("downloading:") || status.startsWith("waiting:") ||
            status.startsWith("inprogress:") || status.startsWith("installing:")
        scope.launch {
            var hold: AutoCloseable? = null
            var cap: Job? = null
            combine(firmwareControl.statusFlow(), languageControl.statusFlow()) { fw, lang ->
                transferring(fw) || transferring(lang)
            }.distinctUntilChanged().collect { busy ->
                if (busy && hold == null) {
                    val h = sleepGuard?.holdAwake("Firmware or language pack transfer to the watch") ?: return@collect
                    hold = h
                    cap = scope.launch {
                        delay(TRANSFER_AWAKE_MAX)
                        log.warn { "Watch transfer still running after ${TRANSFER_AWAKE_MAX.inWholeMinutes} min; letting the phone sleep again" }
                        h.close()
                    }
                } else if (!busy) {
                    cap?.cancel(); cap = null
                    hold?.close(); hold = null
                }
            }
        }
    }

    private fun noteWatchOp(status: String) {
        if (status.startsWith("downloading:") || status.startsWith("waiting:") ||
            status.startsWith("inprogress:") || status.startsWith("reboot:") || status.startsWith("prf:") ||
            status.startsWith("installing:")) {
            lastWatchOpMs = System.currentTimeMillis()
        }
    }
}

internal class DbusNotificationListenerConnection(
    private val notificationFlow: Flow<NotificationEvent>,
    private val scope: CoroutineScope,
    /** Read live off the config store, so a `call.dialer_apps` edit applies without a restart. */
    private val dialerApps: () -> List<String>,
    private val dialerNameCache: DialerNameCache,
    // The shared choke point: per-app tracking/mute/style + build + send + route now live here, used by
    // extensions too. This bridge just turns a desktop notification into a [NotifRequest]. A supplier:
    // libpebble3 builds this bridge with its graph, the notifier only after (it needs the graph's DAOs);
    // nothing is forwarded before init().
    private val watchNotifier: () -> WatchNotifier,
    // Delivers wrist dismiss/reply/actions back to the desktop, and tracks server restarts and closes.
    private val desktopOwner: DesktopNotifOwner,
    /** `notification.open_action`, read per notification. */
    private val openActionOn: () -> Boolean,
    /** The call the watch shows ([CallArbiter.shown]). */
    private val callShown: () -> Flow<CallKey?>,
    /** Voice messages as text (`voice.*`). */
    private val voiceNotes: VoiceNotes,
    /** A logind sleep block ([SleepGuard.holdAwake]) while one is transcribed. */
    private val keepAwake: (why: String) -> AutoCloseable = { AutoCloseable {} },
    /** Whether the watch gets a KClock ring from [KClockMonitor]; waits a moment for one about to be reported. */
    private val clockRings: suspend (ClockKind) -> Boolean = { false },
) : NotificationListenerConnection {
    private val log = KotlinLogging.logger {}

    override fun init(libPebble: LibPebble) {
        log.info { "DBus notification listener connection initialized" }
        scope.launch {
            notificationFlow.collect { event ->
                if (event !is NotificationEvent.Posted) {
                    desktopOwner.onEvent(event)
                    return@collect
                }
                val notification = event.notification
                if (isDialerApp(dialerApps(), notification.appName, notification.appId)) {
                    // Off the collector: waiting for the call must not hold up other notifications.
                    scope.launch { onDialerNotification(notification) }
                    return@collect
                }
                if (isNeoChatRing(notification)) {
                    scope.launch { onNeoChatRing(notification) }
                    return@collect
                }
                if (kclockCountdown(notification)) return@collect
                kclockRing(notification)?.let { kind ->
                    scope.launch { onKClockRing(notification, kind) }
                    return@collect
                }
                // Read at once: the file goes with the notification.
                val note = notification.voiceNote?.takeIf { voiceNotes.ready() }?.let(voiceNotes::read)
                // Off the collector: a note takes seconds, which must not hold up other notifications.
                if (note != null) scope.launch { forwardVoiceNote(notification, note) } else forward(notification)
            }
        }
    }

    /**
     * A voice message goes to the watch once, with what it says under NeoChat's own text ("Anna: Voice message"),
     * or as it is when that can't be told in time. One closed on the desktop meanwhile isn't sent at all.
     */
    private suspend fun forwardVoiceNote(notification: IncomingNotification, note: ByteArray) {
        val ref = DesktopNotifRef.of(notification) ?: return
        var awake: AutoCloseable? = null
        try {
            val itemId = forward(notification) { body ->
                awake = keepAwake("Voice message to text")
                val text = textUntilDropped(ref, note)
                when {
                    desktopOwner.droppedWhileHeld(ref) -> {
                        log.info { "Voice message from ${notification.appName} not forwarded: closed on the desktop meanwhile" }
                        null
                    }
                    text == null -> body
                    else -> "$body\n$text".trim()
                }
            }
            // Closed after that last look, while the notification was being built: no route was there to clear it by.
            if (itemId != null && desktopOwner.droppedWhileHeld(ref)) watchNotifier().retract(itemId)
        } finally {
            awake?.close()
        }
    }

    /** What [note] says, or null as soon as its notification is closed: the engine then stops, free for the next. */
    private suspend fun textUntilDropped(ref: DesktopNotifRef, note: ByteArray): String? = coroutineScope {
        val text = async { voiceNotes.text(note) }
        val dropped = async { desktopOwner.awaitDropped(ref); null }
        select<String?> {
            text.onAwait { it }
            dropped.onAwait { it }
        }.also { coroutineContext.cancelChildren() }
    }

    /**
     * A dialer's title is the caller-name fallback. Its notification is held back while the watch shows a
     * modem call (on its native call screen) and forwarded otherwise, so Missed call still alerts. The
     * dialer and ModemManager see a call at about the same moment, so wait briefly for the call to show.
     */
    private suspend fun onDialerNotification(notification: IncomingNotification) {
        dialerNameCache.record(notification.summary)
        if (callShown().showsCallOf(CallSource.MODEM, CALL_WAIT_MS)) {
            log.info { "Suppressed dialer notification from ${notification.appName} during a call (name='${notification.summary}')" }
        } else {
            forward(notification)
        }
    }

    /**
     * NeoChat's "incoming call" notification is dropped when the watch has that call, also one Do Not Disturb keeps
     * from ringing: this one is urgent and would get through. It is forwarded, with its buttons, from a NeoChat
     * without the call interface and while another call has the watch.
     */
    private suspend fun onNeoChatRing(notification: IncomingNotification) {
        if (callShown().showsCallOf(CallSource.NEOCHAT, CALL_WAIT_MS)) {
            log.info { "Suppressed NeoChat's incoming-call notification: the watch has the call" }
        } else {
            forward(notification)
        }
    }

    /**
     * KClock's own notification for a ring, which it posts only while the session is unlocked: dropped when the watch
     * has that ring from [KClockMonitor], forwarded with `alarms.alerts` off or from a KClock that doesn't report it.
     */
    private suspend fun onKClockRing(notification: IncomingNotification, kind: ClockKind) {
        if (clockRings(kind)) {
            log.info { "Suppressed KClock's notification '${notification.summary}': the watch has the ${kind.fallbackName.lowercase()}" }
        } else if (DesktopNotifRef.of(notification)?.let(desktopOwner::droppedWhileHeld) != true) {
            forward(notification)
        }
    }

    /** The watch item it became; null when it wasn't sent. */
    private suspend fun forward(notification: IncomingNotification, finishBody: (suspend (String) -> String?)? = null): Uuid? {
        val ref = DesktopNotifRef.of(notification) ?: return null
        // Reply and named actions go back through the server (Plasma's org.kde.NotificationManager),
        // so they're only offered when that server has the method; otherwise a button that always
        // fails would be worse than none. The canned list is filled in by WatchNotifier.
        val caps = desktopOwner.capabilitiesFor(notification)
        val replyLabel = inlineReplyLabel(notification.actions)
        val reply = replyLabel?.takeIf { caps.invokeReply }?.let { ReplySpec(label = it) }
        val actions = desktopWristActions(notification.actions, caps, openActionOn(), MAX_WRIST_ACTIONS)
        // Where the app name goes (notification.app_name), per-app mute/style and the "Mute" action
        // are applied in WatchNotifier. The desktop ref rides in the route as the owner token, so a
        // wrist dismiss/reply reaches the original notification.
        val markup = desktopOwner.bodyIsMarkup(notification)
        // A picture the notification is about: a linked image file (x-kde-urls), else a web notification's
        // image in the body (Chromium on Plasma). Not the sender's avatar.
        val image = (notification.attachment ?: if (markup) firstImageSrc(notification.body) else null)
            ?.let(ImageSource::parse)
        // A chat message names its conversation as the Sender (the 4.48 banner, the history's group) and, when
        // its title also names who wrote, that person as the title with the conversation as the subtitle.
        val chat = if (isNeoChat(notification.appName, notification.appId)) {
            neoChatTitle(notification.summary, fromPush = notification.actions.none { (key, _) -> key == "default" })
        } else null
        return watchNotifier().push(
            NotifRequest(
                appName = notification.appName,
                title = chat?.person ?: notification.summary,
                subtitle = chat?.person?.let { chat.conversation },
                sender = chat?.conversation,
                chat = desktopChat(notification, chat, takesReply = replyLabel != null),
                // The watch draws text; a body the desktop draws as markup is converted first.
                body = if (markup) markupToPlainText(notification.body) else notification.body,
                actions = actions,
                reply = reply,
                appIcon = TimelineIcon.GenericSms.takeIf { isSpacebar(notification) },
                transient = notification.transient,
                image = image,
                urgent = notification.urgent,
                finishBody = finishBody,
            ),
            ownerId = desktopOwner.id,
            ownerToken = ref.encode(),
        )
    }
}

/**
 * libpebble3's watch-side notification actions and wrist replies ([JvmNotificationActions]) before the
 * [WatchActionRouter] behind them exists: libpebble3's graph takes them as it is built, and the router needs
 * the graph's DAOs. [attach] runs right after the graph is built, before libPebble.init(), so no watch can
 * act on a notification before it.
 */
private class LateNotificationActions : JvmNotificationActions {
    @Volatile private var router: JvmNotificationActions? = null

    fun attach(target: JvmNotificationActions) {
        check(router == null) { "notification actions already attached" }
        router = target
    }

    private fun target(): JvmNotificationActions = router ?: error("watch notification action before the router was attached")

    override suspend fun invoke(itemId: Uuid, action: BaseAction, attributes: List<TimelineItem.Attribute>): TimelineActionResult =
        target().invoke(itemId, action, attributes)

    override fun onDisplayedItem(itemId: Uuid?) = target().onDisplayedItem(itemId)

    override suspend fun replyToDisplayedNotification(text: String, at: kotlin.time.Instant): DisplayedNotificationReplyResult =
        target().replyToDisplayedNotification(text, at)

    /** False before the router is attached: nothing can be on the watch's screen yet. */
    override fun canReplyToDisplayedNotification(at: kotlin.time.Instant): Boolean =
        router?.canReplyToDisplayedNotification(at) ?: false
}

/** App actions offered on the wrist besides Reply, Open, the two Mutes and Dismiss. */
private const val MAX_WRIST_ACTIONS = 3

/** How long a call's notification waits for the call itself to be reported. */
private const val CALL_WAIT_MS = 1_500L

/** Whether a notification comes from one of [dialerApps]: its app name or desktop-entry id, exact and
 *  case-insensitive. A substring match would take "Microphone" for "phone". */
internal fun isDialerApp(dialerApps: List<String>, appName: String, appId: String?): Boolean =
    dialerApps.any { it.equals(appName, ignoreCase = true) || (appId != null && it.equals(appId, ignoreCase = true)) }

internal fun perAppIcon(code: String?, appName: String, appIcon: TimelineIcon? = null): TimelineIcon =
    code?.let(::timelineIconOf) ?: appIcon ?: iconForApp(appName)



/** Format an epoch-seconds timestamp as a short relative age ("just now"/"5 min ago"/"2h ago"/
 *  "yesterday"/"3d ago"); "never" for a non-positive (unset) timestamp. Used for the GUI's lastSync /
 *  last-connected strings. */
internal fun relAge(epochSec: Long): String {
    if (epochSec <= 0L) return "never"
    val d = System.currentTimeMillis() / 1000 - epochSec
    return when {
        d < 60 -> "just now"
        d < 3600 -> "${d / 60} min ago"
        d < 86_400 -> "${d / 3600}h ago"
        d < 172_800 -> "yesterday"
        else -> "${d / 86_400}d ago"
    }
}

internal fun isMutedNow(item: NotificationAppItem, now: kotlin.time.Instant): Boolean {
    item.muteExpiration?.let { return it.instant > now }
    return when (item.muteState) {
        MuteState.Always -> true
        MuteState.Never, MuteState.Exempt -> false
        MuteState.Weekdays, MuteState.Weekends -> {
            // java.time DayOfWeek: Mon=1..Sun=7; %7 maps to the firmware's Sunday=0 indexing.
            val sundayZero = java.time.LocalDate.now().dayOfWeek.value % 7
            (item.muteState.value.toInt() and (1 shl sundayZero)) != 0
        }
    }
}

// No Rebble account / remote locker / cloud analytics in standalone mode — every remote method is a
// no-op EXCEPT uploadAnalyticsHeartbeat: the watch's hourly analytics heartbeat (the same blob the
// official app forwards to its cloud) reaches us here, and instead of dropping it we hand it to the
// local [HeartbeatStore] (when battery.heartbeat is on) to decode the battery fields, and to the
// battery-full alert (a Classic watch's only battery level) — no egress.
private class StoandlWebServices(
    private val heartbeatStoreRef: AtomicReference<HeartbeatStore?>,
    private val onHeartbeat: (payload: ByteArray, serial: String) -> Unit,
) : WebServices {
    // No account, so no remote locker: a sync never prunes or re-adds entries (store installs stay local).
    // The account seam (not built): GET <restBase>/v1/locker with a boot.rebble.io token, mapped here, merging
    // both stores' entries (Locker.update deletes the non-sideloaded entries a sync doesn't return).
    override suspend fun fetchLocker() = null
    // "removed from remote" is trivially true, so Locker.removeApp() deletes the local entry and its pbw; a
    // store app's removal is local while there is no account. The account seam: DELETE the entry's removeLink.
    override suspend fun removeFromLocker(id: Uuid) = true
    // Firmware checks are FirmwareControl's (opt-in, own sources); libpebble3's own check always finds
    // nothing, so there is no cached result for `force` to bypass.
    override suspend fun checkForFirmwareUpdate(watch: WatchInfo, force: Boolean) =
        io.rebble.libpebblecommon.connection.FirmwareUpdateCheckResult.FoundNoUpdate
    override fun uploadMemfaultChunk(chunk: ByteArray, watchInfo: WatchInfo) {}
    override fun uploadAnalyticsHeartbeat(payload: ByteArray, watchInfo: WatchInfo) {
        heartbeatStoreRef.get()?.record(payload, watchInfo.serial, watchInfo.runningFwVersion.stringVersion)
        onHeartbeat(payload, watchInfo.serial)
    }
}

private object NoOpTokenProvider : TokenProvider {
    override suspend fun getDevToken(): String? = null
}


private val appIconMappings: List<Pair<String, TimelineIcon>> = listOf(
    // Messaging — specific compound names before their components
    "facebook messenger" to TimelineIcon.NotificationFacebookMessenger,
    "google hangouts" to TimelineIcon.NotificationGoogleHangouts,
    "google messenger" to TimelineIcon.NotificationGoogleMessenger,
    "google chat" to TimelineIcon.NotificationGoogleChat,
    "google inbox" to TimelineIcon.NotificationGoogleInbox,
    "google maps" to TimelineIcon.NotificationGoogleMaps,
    "google tasks" to TimelineIcon.NotificationGoogleTasks,
    "google photos" to TimelineIcon.NotificationGooglePhotos,
    "home assistant" to TimelineIcon.NotificationHomeAssistant,
    "kakaotalk" to TimelineIcon.NotificationKakaoTalk,
    "blackberry" to TimelineIcon.NotificationBlackberryMessenger,
    "unifi" to TimelineIcon.NotificationUnifiProtect,
    "yahoo mail" to TimelineIcon.NotificationYahooMail,
    // Individual apps
    "signal" to TimelineIcon.NotificationSignal,
    "discord" to TimelineIcon.NotificationDiscord,
    "telegram" to TimelineIcon.NotificationTelegram,
    "slack" to TimelineIcon.NotificationSlack,
    "whatsapp" to TimelineIcon.NotificationWhatsapp,
    "skype" to TimelineIcon.NotificationSkype,
    "zoom" to TimelineIcon.NotificationZoom,
    "teams" to TimelineIcon.NotificationTeams,
    "element" to TimelineIcon.NotificationElement,
    "bluesky" to TimelineIcon.NotificationBluesky,
    "twitter" to TimelineIcon.NotificationTwitter,
    "instagram" to TimelineIcon.NotificationInstagram,
    "facebook" to TimelineIcon.NotificationFacebook,
    "linkedin" to TimelineIcon.NotificationLinkedIn,
    "snapchat" to TimelineIcon.NotificationSnapchat,
    "viber" to TimelineIcon.NotificationViber,
    "wechat" to TimelineIcon.NotificationWeChat,
    "hipchat" to TimelineIcon.NotificationHipChat,
    "hangouts" to TimelineIcon.NotificationGoogleHangouts,
    "kik" to TimelineIcon.NotificationKik,
    "kakao" to TimelineIcon.NotificationKakaoTalk,
    "line" to TimelineIcon.NotificationLine,
    "gmail" to TimelineIcon.NotificationGmail,
    "outlook" to TimelineIcon.NotificationOutlook,
    "yahoo" to TimelineIcon.NotificationYahooMail,
    "steam" to TimelineIcon.NotificationSteam,
    "twitch" to TimelineIcon.NotificationTwitch,
    "youtube" to TimelineIcon.NotificationYoutube,
    "duolingo" to TimelineIcon.NotificationDuolingo,
    "threads" to TimelineIcon.NotificationThreads,
    "amazon" to TimelineIcon.NotificationAmazon,
    "ebay" to TimelineIcon.NotificationEbay,
    "beeper" to TimelineIcon.NotificationBeeper,
    "lighthouse" to TimelineIcon.NotificationLighthouse,
    // Generic categories
    "calendar" to TimelineIcon.TimelineCalendar,
    "alarm" to TimelineIcon.AlarmClock,
    "clock" to TimelineIcon.AlarmClock,
    "mail" to TimelineIcon.GenericEmail,
    "email" to TimelineIcon.GenericEmail,
    "thunderbird" to TimelineIcon.GenericEmail,
    "evolution" to TimelineIcon.GenericEmail,
    "geary" to TimelineIcon.GenericEmail,
    "kmail" to TimelineIcon.GenericEmail,
    "sms" to TimelineIcon.GenericSms,
    "messages" to TimelineIcon.GenericSms,
    "phone" to TimelineIcon.IncomingPhoneCall,
)

private fun iconForApp(appName: String): TimelineIcon {
    val lower = appName.lowercase()
    return appIconMappings.firstOrNull { (keyword, _) -> lower.contains(keyword) }?.second
        ?: TimelineIcon.NotificationGeneric
}

/** Snapshot of the whole locker (watchfaces first, then watchapps, then plugin-only pbws). libpebble3's
 *  Plugin view also lists watchapps that carry a plugin, so entries are de-duplicated by uuid. */
private fun allApps(lp: LibPebble): List<LockerWrapper> = runBlocking { lockerApps(lp) }

/** [allApps] for a coroutine. */
private suspend fun lockerApps(lp: LibPebble): List<LockerWrapper> =
    withTimeoutOrNull(5_000) {
        val faces = lp.getLocker(AppType.Watchface, null, 1000).first()
        val apps = lp.getLocker(AppType.Watchapp, null, 1000).first()
        val plugins = lp.getLocker(AppType.Plugin, null, 1000).first()
        (faces + apps + plugins).distinctBy { it.properties.id }
    } ?: emptyList()

/** [oversizedIconNote] for the `.pbw` [file] on the connected watch: its platform's menu icon against its
 *  firmware. Empty without a watch or when the icon can't be read (the install already succeeded). */
private fun oversizedIconNoteFor(libPebbleRef: AtomicReference<LibPebble?>, file: File): String {
    val info = libPebbleRef.connectedDevice<CommonConnectedDevice>()?.watchInfo ?: return ""
    val size = runCatching { launcherIconSize(file, info.platform.watchType) }
        .onFailure { log.debug(it) { "Menu icon size of ${file.name}" } }.getOrNull()
    return oversizedIconNote(size, info.runningFwVersion)
}

/** Resolve [query] to locker apps ([matchApps]). May return 0, 1 or many. */
private fun resolve(lp: LibPebble, query: String): List<LockerWrapper> = matchApps(allApps(lp), query)

@DBusInterfaceName("org.bluez.Adapter1")
private interface BluezAdapter1Ctl : DBusInterface {
    @Suppress("FunctionName")
    fun RemoveDevice(device: DBusPath)
}

private const val SYSTEMD_BUS_NAME = "org.freedesktop.systemd1"
private const val SYSTEMD_OBJECT_PATH = "/org/freedesktop/systemd1"
/** How long `Restart()` waits before asking systemd, so its D-Bus reply leaves first. */
private const val RESTART_REPLY_GRACE_MS = 300L

/** The (user) service manager, for `Restart()`. */
@DBusInterfaceName("org.freedesktop.systemd1.Manager")
private interface SystemdManager : DBusInterface {
    @Suppress("FunctionName")
    fun GetUnitByPID(pid: UInt32): DBusPath
    @Suppress("FunctionName")
    fun ResetFailedUnit(name: String)
    @Suppress("FunctionName")
    fun RestartUnit(name: String, mode: String): DBusPath
}

@DBusInterfaceName("org.bluez.Device1")
private interface BluezDevice1Ctl : DBusInterface {
    @Suppress("FunctionName")
    fun Disconnect()
}

private const val ORG_BLUEZ = "org.bluez"
private const val BLUEZ_DEVICE1 = "org.bluez.Device1"
// Pebble BLE manufacturer-data company IDs (mirrors libpebble3's BluezBleScanner).
private val PEBBLE_VENDOR_IDS = setOf(0x0154, 0x0EEA)

private fun variantValue(v: Any?): Any? = unwrapVariant(v)

/**
 * Removes stale BlueZ bonds for Pebble watches that are bonded but NOT currently connected.
 *
 * When the watch side is wiped (factory reset / "forget" on the watch) but BlueZ still holds the
 * old bond, `Device1.Pair()` short-circuits with "Already Paired" and the watch refuses the stale
 * encryption — so a fresh pairing never completes and re-pairing silently fails. Restarting
 * Bluetooth does NOT help: bonds live in /var/lib/bluetooth and survive a BT restart. The only fix
 * is to delete BlueZ's side of the bond so the next pairing runs a genuine SMP exchange.
 *
 * Called at the start of an explicit `stoandl watch pair`, where a non-connected bonded Pebble can only be
 * a leftover. Connected devices are never touched. Returns the display names of the bonds cleared.
 */
private fun clearStalePebbleBonds(): List<String> {
    val removed = mutableListOf<String>()
    val conn = try {
        DBusConnectionBuilder.forSystemBus().withShared(false).build()
    } catch (e: Exception) {
        log.warn { "clearStalePebbleBonds: cannot reach system bus: ${e.message}" }
        return removed
    }
    try {
        val objMgr = conn.getRemoteObject(ORG_BLUEZ, "/", ObjectManager::class.java)
        for ((path, ifaces) in objMgr.GetManagedObjects()) {
            val props = ifaces[BLUEZ_DEVICE1] ?: continue
            if (variantValue(props["Paired"]) as? Boolean != true) continue
            if (variantValue(props["Connected"]) as? Boolean == true) continue // never disturb a live link
            val name = (variantValue(props["Name"]) as? String)
                ?: (variantValue(props["Alias"]) as? String) ?: ""
            val md = variantValue(props["ManufacturerData"]) as? Map<*, *>
            val isPebble = name.startsWith("Pebble", ignoreCase = true) ||
                md?.keys?.any { (it as? Number)?.toInt() in PEBBLE_VENDOR_IDS } == true
            if (!isPebble) continue
            val adapterPath = path.toString().substringBeforeLast("/dev_") // -> /org/bluez/hciN
            try {
                conn.getRemoteObject(ORG_BLUEZ, adapterPath, BluezAdapter1Ctl::class.java)
                    .RemoveDevice(DBusPath(path.toString()))
                val label = name.ifEmpty { path.toString() }
                log.info { "Cleared stale Pebble bond: $label ($path)" }
                removed += label
            } catch (e: Exception) {
                log.warn { "RemoveDevice($path) failed: ${e.message}" }
            }
        }
    } catch (e: Exception) {
        log.warn { "clearStalePebbleBonds failed: ${e.message}" }
    } finally {
        conn.disconnect()
    }
    return removed
}

/**
 * One `ListWatches` record, `name\tstate\tbattery\ttransport\tcolor\taccent\tshape\tupdating`; the
 * WatchesChanged signal diffs the same records. `recovery` is a watch connected in its recovery firmware
 * (PRF): reachable for a firmware flash, a core dump and logs (they take any [CommonConnectedDevice]), but
 * not a [ConnectedPebbleDevice], so everything else treats it as absent. Battery and transport
 * (`ActiveDevice.usingBtClassic`) are only known on a live link; empty otherwise.
 *
 * The case: `color`/`accent` are `#rrggbb` from libpebble3's [WatchColor] table (the one colour source; the
 * GUI keeps no copy), empty for a watch that reports none or one the table lacks; `shape` is `round` for a
 * Time Round or Round 2 case, else `rect`, from the watch's hardware platform once it is known (a colour
 * code can be missing or point at another model: the table has no entry for a polished Time Round and
 * gives its old numbers to the Pebble 2 Duo), from the colour's otherwise (a watch seen only in a scan). `updating` is `reboot:<version>` while a watch reconnects after
 * an install rebooted it, `prf:<version>` while it reboots into recovery to install a downgrade, else
 * empty: libpebble3 keeps that only on a connecting watch, from the state its last link ended in, so it
 * clears once the watch is back (a later link that ends without an install replaces it).
 */
internal fun watchRecord(d: PebbleDevice): String {
    val state = when (d) {
        is ConnectedPebbleDevice -> "connected"
        is ConnectedPebbleDeviceInRecovery -> "recovery"
        is ConnectingPebbleDevice -> "connecting"
        else -> "disconnected"
    }
    val live = d as? CommonConnectedDevice
    val battery = live?.batteryLevel?.toString() ?: ""
    val transport = live?.let { if (it.usingBtClassic) "classic" else "ble" } ?: ""
    val color = d.color()?.takeIf { it != WatchColor.Unknown }
    val platform = (d as? KnownPebbleDevice)?.watchType?.takeIf { it != WatchHardwarePlatform.UNKNOWN }?.watchType
        ?: color?.platform
    val shape = if (platform == WatchType.CHALK || platform == WatchType.GABBRO) "round" else "rect"
    val updating = (d as? ConnectingPebbleDevice)?.rebootingForFirmwareUpdate?.let {
        (if (it.viaPrf) "prf:" else "reboot:") + it.update.version.stringVersion
    } ?: ""
    return listOf(
        d.displayName(), state, battery, transport,
        color?.let { rgbHex(it.color) } ?: "", color?.accentColor?.let(::rgbHex) ?: "", shape, updating,
    ).joinToString("\t")
}

/** An ARGB colour as `#rrggbb` (alpha dropped). */
private fun rgbHex(argb: Long): String = "#%06x".format(argb and 0xFFFFFF)

/** Extracts /org/bluez/hciN/dev_XX… from a PebbleBleIdentifier asString ({"object_path":"…"}). */
private fun bluezObjectPath(identifierAsString: String): String? =
    Regex(""""object_path"\s*:\s*"([^"]+)"""").find(identifierAsString)?.groupValues?.get(1)

/**
 * True ONLY when the BlueZ device object EXISTS and reports Paired=false — a genuine host-side bond
 * removal (e.g. `bluetoothctl remove`). The fork's [isBonded] returns false even when the device object
 * is merely ABSENT (a transient/away BLE device whose rotating-RPA object BlueZ dropped, or a watch we
 * drive over BT Classic so its "Pebble Time LE" BLE object comes and goes) — that is NOT a removed bond
 * and must not trigger the host-bond-lost forget/notify (the spurious "Pebble pairing removed" alert).
 * Here an absent/unreachable object → false (away, not removed).
 */
private fun bluezBondGenuinelyRemoved(devicePath: String): Boolean {
    val conn = try {
        DBusConnectionBuilder.forSystemBus().withShared(false).build()
    } catch (e: Exception) {
        return false
    }
    return try {
        val props = conn.getRemoteObject(ORG_BLUEZ, devicePath, Properties::class.java)
        val paired = props.Get<Any>(BLUEZ_DEVICE1, "Paired")
        val isPaired = when (paired) {
            is Boolean -> paired
            is Variant<*> -> paired.value as? Boolean ?: true
            else -> true
        }
        !isPaired  // object present AND not paired = a real host-side removal
    } catch (e: Exception) {
        false  // object absent / unreachable → away, not a removed bond
    } finally {
        try { conn.disconnect() } catch (_: Exception) {}
    }
}

/** Whether BlueZ reports the device at [devicePath] Connected (its radio link is up); false when it
 *  can't be read. */
private fun bluezLinkUp(devicePath: String): Boolean {
    val conn = try {
        DBusConnectionBuilder.forSystemBus().withShared(false).build()
    } catch (e: Exception) {
        return false
    }
    return try {
        variantValue(conn.getRemoteObject(ORG_BLUEZ, devicePath, Properties::class.java).Get<Any>(BLUEZ_DEVICE1, "Connected")) == true
    } catch (e: Exception) {
        false
    } finally {
        try { conn.disconnect() } catch (_: Exception) {}
    }
}

/** BlueZ object path of a BR/EDR device by MAC (any adapter), or null if BlueZ doesn't know it. */
private fun classicDevicePath(mac: String): String? {
    val suffix = "dev_" + mac.trim().uppercase().replace(":", "_")
    val conn = try {
        DBusConnectionBuilder.forSystemBus().withShared(false).build()
    } catch (e: Exception) {
        return null
    }
    return try {
        conn.getRemoteObject(ORG_BLUEZ, "/", ObjectManager::class.java)
            .GetManagedObjects().keys
            .map { it.toString() }
            .firstOrNull { it.endsWith("/$suffix") }
    } catch (e: Exception) {
        null
    } finally {
        try { conn.disconnect() } catch (_: Exception) {}
    }
}

/** Removes a single BlueZ bond by device object path via Adapter1.RemoveDevice. Returns true on success. */
private fun removeBluezBond(devicePath: String): Boolean {
    val adapterPath = devicePath.substringBeforeLast("/dev_") // -> /org/bluez/hciN
    val conn = try {
        DBusConnectionBuilder.forSystemBus().withShared(false).build()
    } catch (e: Exception) {
        log.warn { "removeBluezBond: cannot reach system bus: ${e.message}" }
        return false
    }
    return try {
        conn.getRemoteObject(ORG_BLUEZ, adapterPath, BluezAdapter1Ctl::class.java)
            .RemoveDevice(DBusPath(devicePath))
        log.info { "Removed stale BlueZ bond: $devicePath" }
        true
    } catch (e: Exception) {
        val m = e.message ?: ""
        // The device object being already gone (e.g. `bluetoothctl remove`, or the host-bond-lost path
        // where isBonded was already false) is the desired end state, not a failure — don't cry WARN.
        if (m.contains("Does Not Exist") || m.contains("doesn't exist") || m.contains("UnknownObject")) {
            log.debug { "removeBluezBond($devicePath): bond already gone" }
            true
        } else {
            log.warn { "removeBluezBond($devicePath) failed: $m" }
            false
        }
    } finally {
        conn.disconnect()
    }
}

/**
 * Drops the BLE link to a watch via BlueZ Device1.Disconnect, WITHOUT touching libpebble3's
 * connectGoal. Used on shutdown so the watch sees us go down and re-advertises (otherwise it stays
 * believing it's connected and ignores the next session's connection attempts) — but, unlike
 * watchConnector.requestDisconnection(), it leaves connectGoal=true so the next launch reconnects.
 */
private fun disconnectBluezDevice(devicePath: String) {
    val conn = try {
        DBusConnectionBuilder.forSystemBus().withShared(false).build()
    } catch (e: Exception) {
        log.warn { "disconnectBluezDevice: cannot reach system bus: ${e.message}" }
        return
    }
    try {
        conn.getRemoteObject(ORG_BLUEZ, devicePath, BluezDevice1Ctl::class.java).Disconnect()
        log.info { "Disconnected BLE link on shutdown: $devicePath" }
    } catch (e: Exception) {
        log.warn { "disconnectBluezDevice($devicePath) failed: ${e.message}" }
    } finally {
        conn.disconnect()
    }
}

/**
 * The live actuation surface behind the GUI's Sync + Settings screens, implemented by
 * [PebbleIntegration] (which owns the service refs + the [ConfigStore]) and delegated to by
 * [StoandlControlImpl]. Every method persists to `stoandl.conf`, reloads the store, and re-reconciles
 * the affected subsystem, so changes take effect without a daemon restart.
 */
internal interface SyncControl {
    /** GetSyncStatus rows: `service\tenabled|disabled\tavailable|unavailable\tlastSync\tkey`. */
    fun status(): List<String>
    /** SetSyncEnabled: write one of the five boolean sync masters (an alias of [setConfig]). */
    fun setEnabled(service: String, enabled: Boolean): String
    /** GetConfig rows: `key\tvalue` over the current (live) config. */
    fun getConfig(): List<String>
    /** Persist + live-apply a single GUI config key. */
    fun setConfig(key: String, value: String): String
    /** Restart the daemon through its service manager (see `Restart()`). */
    fun restart(): String
    /** Geocode a place name for `weather.locations` (gated on weather.enabled + weather.place_search). */
    fun searchWeatherPlace(query: String): String
    /** Upsert a `weather.locations` entry by name; persists + re-applies weather. */
    fun addWeatherLocation(name: String, latitude: Double, longitude: Double): String
    /** Editable calendar sources as `id\ttype\turl\tusername\tlabel` records (never the password). */
    fun listCalendarSources(): List<String>
    /** Add a calendar source ([type] ∈ caldav/ical/ics); persists + re-syncs. `ok:<id>\t<backend>`. */
    fun addCalendarSource(type: String, url: String, username: String, password: String): String
    /** Edit a calendar source by id (blank password keeps the stored one); persists + re-syncs. */
    fun updateCalendarSource(id: String, url: String, username: String, password: String): String
    /** Remove a calendar source by id (and its stored password); persists + re-syncs. */
    fun removeCalendarSource(id: String): String
    /** Save a to-do in `calendar.todos` (AddTodo). */
    fun addTodo(title: String, due: String, note: String): String
    /** The to-dos waiting to be sent (PendingTodos). */
    fun pendingTodos(): List<String>
}

private class StoandlControlImpl(
    private val libPebbleRef: AtomicReference<LibPebble?>,
    private val callArbiter: AtomicReference<CallArbiter?>,
    private val weatherSyncRef: AtomicReference<WeatherSync?>,
    private val watchPrefsControlRef: AtomicReference<WatchPrefsControl?>,
    private val calendarSyncRef: AtomicReference<LinuxSystemCalendar?>,
    private val firmwareControl: FirmwareControl,
    private val languageControl: LanguageControl,
    private val screenshotControl: ScreenshotControl,
    private val logsControl: LogsControl,
    private val watchTasks: WatchTasks,
    private val debugControl: DebugControl,
    private val developerControl: DeveloperControl,
    // Null when notification.per_app is off.
    private val notificationAppsControl: NotificationAppsControl?,
    private val globalMute: GlobalMute,
    private val chatMutes: ChatMutes,
    // Null when health.export is off (no exporter to re-project on demand).
    private val healthExporterRef: AtomicReference<HealthExporter?>,
    // Battery insights sources: heartbeat (primary) is preferred; the GATT-level series is the fallback.
    // Both null when their config switch is off.
    private val batteryStoreRef: AtomicReference<BatteryStore?>,
    private val heartbeatStoreRef: AtomicReference<HeartbeatStore?>,
    private val extensionManager: ExtensionManager,
    private val scope: CoroutineScope,
    private val pairingGate: PairingGate,
    private val pairingState: AtomicReference<String>,
    private val pairingConfirmation: PairingConfirmation,
    // Shared with the outer module's agent callback (onPairingConfirm): the monitor sets these around a
    // client-initiated window; the agent reads them to decide whether to block for ConfirmPairing.
    private val requireConfirm: AtomicBoolean,
    private val pairingResult: AtomicReference<CompletableDeferred<String>?>,
    private val bondCache: ConcurrentHashMap<String, Boolean>,
    // The live Sync/Settings actuation (GetSyncStatus/SetSyncEnabled/GetConfig/SetConfig delegate here),
    // owned by PebbleIntegration which holds the service refs + the live config store.
    private val syncControl: SyncControl,
    // Global allow/block notification filters (NotifListFilters/AddFilter/RemoveFilter).
    private val notificationFilters: NotificationFilters,
    // The shared send choke point — used by SendTestNotification to inject a debug notification.
    private val watchNotifier: WatchNotifier,
    // The live MPRIS bridge (built lazily on first connect), read by MusicStatus. A supplier because
    // it may still be null when this impl is constructed.
    private val musicControl: () -> MprisMusicControl?,
    // Resume signal (SleepGuard.resumed): the pairing monitor's timeout runs on the wall clock, like the
    // gate's, and is re-checked on every resume.
    private val wakeups: () -> Flow<Unit>,
    // Speech to text (VoiceStatus, Transcribe).
    private val voiceControl: VoiceControl,
    // Text to speech on this device (TtsStatus, Speak, StopSpeaking).
    private val ttsService: TtsService,
    // Plugins and app permissions (Plugin*, Perm*).
    private val pluginControl: PluginControl,
    // Named custom vibes (NotifSetVibePattern, NotifStyleChoices, NotifVibeTest).
    private val vibePatterns: VibePatterns,
    // Disconnect / Connect / LinkPause.
    private val manualDisconnect: ManualDisconnect,
    private val quietTimeHeld: () -> Boolean,
    // A firmware or language update (and its reboot) needs the link: Disconnect refuses meanwhile.
    private val watchUpdateRunning: () -> Boolean,
    // The Send Text app: its favourites, status and a test send (*Chat*).
    private val chatControl: ChatControl,
    // The app store (StoreSources, SearchStore, StoreDetails, StoreImage, InstallStoreApp, StoreUpdates).
    private val storeService: StoreService,
    // True only when Bluetooth is usable: libpebble3's state (a BlueZ adapter exists and is powered).
    private val btOn: () -> Boolean,
) : StoandlControl {
    private val log = KotlinLogging.logger {}

    // Local menu-icon extraction from cached .pbw files (no LibPebble dependency — pure disk).
    private val appIconExtractor = AppIconExtractor()

    override fun isRemote() = false
    override fun getObjectPath() = STOANDL_OBJECT_PATH

    override fun Version(): String = de.yoxcu.stoandl.BuildInfo.version

    override fun BluetoothStatus(): String = if (btOn()) "ok:on" else "ok:off"

    override fun ListWatchPrefs(): List<String> =
        watchPrefsControlRef.get()?.list() ?: emptyList()

    override fun SetWatchPref(id: String, value: String): String {
        val control = watchPrefsControlRef.get() ?: return "notready:libPebble not ready"
        return control.setOne(id, value)
    }

    override fun ResetWatchPrefs(): String {
        val control = watchPrefsControlRef.get() ?: return "notready:libPebble not ready"
        return control.resetAll()
    }

    override fun SyncWeather(): String {
        val ws = weatherSyncRef.get()
            ?: return "error:Weather sync not enabled (set weather.locations in stoandl.conf)"
        return try {
            val n = runBlocking { ws.syncNow() }
            "ok:Weather synced ($n location(s) updated)"
        } catch (e: Exception) {
            log.warn(e) { "SyncWeather failed" }
            "error:${e.message ?: "weather sync failed"}"
        }
    }

    override fun SearchWeatherPlace(query: String): String = syncControl.searchWeatherPlace(query)

    override fun AddWeatherLocation(name: String, latitude: Double, longitude: Double): String =
        syncControl.addWeatherLocation(name, latitude, longitude)

    override fun SyncCalendar(): String {
        val cal = calendarSyncRef.get()
            ?: return "error:Calendar sync not enabled (set calendar.* in stoandl.conf)"
        cal.requestRefresh()
        return "ok:Calendar re-sync requested"
    }

    override fun ListCalendars(): List<String> {
        val lp = libPebbleRef.get() ?: return emptyList()
        val cal = calendarSyncRef.get()
        return try {
            runBlocking { lp.calendars().first() }.map {
                // The 4th column is the owning source id (accountId) so the GUI can nest calendars under
                // their CalDAV account / iCal feed / .ics source; empty for an unknown/legacy calendar. The
                // 5th is the pin icon chosen for it (SetCalendarIcon), by name; empty: the calendar icon.
                "${it.id}\t${it.name}\t${if (it.enabled) "enabled" else "disabled"}\t${cal?.accountIdFor(it.platformId) ?: ""}" +
                    "\t${TimelineIcon.fromCode(it.iconCode)?.name ?: ""}"
            }
        } catch (e: Exception) {
            log.warn(e) { "ListCalendars failed" }
            emptyList()
        }
    }

    override fun ListCalendarSources(): List<String> = syncControl.listCalendarSources()

    override fun AddCalendarSource(type: String, url: String, username: String, password: String): String =
        syncControl.addCalendarSource(type, url, username, password)

    override fun UpdateCalendarSource(id: String, url: String, username: String, password: String): String =
        syncControl.updateCalendarSource(id, url, username, password)

    override fun RemoveCalendarSource(id: String): String = syncControl.removeCalendarSource(id)

    override fun AddTodo(title: String, due: String, note: String): String = syncControl.addTodo(title, due, note)

    override fun PendingTodos(): List<String> = syncControl.pendingTodos()

    override fun SetCalendarEnabled(query: String, enabled: Boolean): String {
        val lp = libPebbleRef.get() ?: return "notready:libPebble not ready"
        return try {
            when (val m = resolveCalendar(runBlocking { lp.calendars().first() }, query)) {
                is CalendarMatch.Refused -> m.status
                is CalendarMatch.Found -> {
                    lp.updateCalendarEnabled(m.calendar.id, enabled)
                    awaitStoredCalendar(lp, m.calendar.id) { it.enabled == enabled }
                    calendarSyncRef.get()?.requestRefresh()
                    "ok:${if (enabled) "Enabled" else "Disabled"} ${m.calendar.name}"
                }
            }
        } catch (e: Exception) {
            log.warn(e) { "SetCalendarEnabled failed" }
            "error:${e.message ?: "failed"}"
        }
    }

    /** libpebble3's updateCalendarEnabled/updateCalendarIcon only launch the write. Answer once the row shows
     *  it ([stored]), or after 2 s, so a client re-reading ListCalendars right after (the GUI does; no signal
     *  follows a choice) sees the new value. */
    private fun awaitStoredCalendar(lp: LibPebble, id: Int, stored: (CalendarEntity) -> Boolean) {
        runBlocking { withTimeoutOrNull(2.seconds) { lp.calendars().first { cs -> cs.any { it.id == id && stored(it) } } } }
    }

    override fun SetCalendarIcon(query: String, icon: String): String {
        val lp = libPebbleRef.get() ?: return "notready:libPebble not ready"
        val choice = when (val c = calendarIconChoice(icon)) {
            is CalendarIconChoice.Refused -> return c.status
            is CalendarIconChoice.Store -> c
        }
        return try {
            when (val m = resolveCalendar(runBlocking { lp.calendars().first() }, query)) {
                is CalendarMatch.Refused -> m.status
                is CalendarMatch.Found -> {
                    // libpebble3 re-syncs the calendar pins itself after storing it.
                    lp.updateCalendarIcon(m.calendar.id, choice.code)
                    awaitStoredCalendar(lp, m.calendar.id) { it.iconCode == choice.code }
                    val name = TimelineIcon.fromCode(choice.code)?.name
                    "ok:${m.calendar.name}: ${if (name != null) "icon $name" else "the calendar icon"}"
                }
            }
        } catch (e: Exception) {
            log.warn(e) { "SetCalendarIcon failed" }
            "error:${e.message ?: "failed"}"
        }
    }

    override fun SideloadApp(path: String): String {
        val lp = libPebbleRef.get() ?: run {
            log.warn { "SideloadApp($path): libPebble not ready" }
            return "notready:libPebble not ready"
        }
        log.info { "SideloadApp: $path" }
        // The daemon's cwd differs from the caller's, so a relative path resolves wrong here; reject
        // it with a clear message rather than the misleading "Pbw does not contain manifest" that a
        // missing file would otherwise produce. (The CLI already sends an absolute path.)
        val file = java.io.File(path)
        if (!file.isAbsolute || !file.isFile) {
            log.warn { "SideloadApp($path): no such file (paths must be absolute on the daemon side)" }
            return "error:No such file: $path"
        }
        return watchTasks.start(WatchTasks.Kind.SIDELOAD, "Installing ${file.name}") {
            if (lp.sideloadApp(Path(path))) "ok:Sideloaded ${file.name}${oversizedIconNoteFor(libPebbleRef, file)}"
            else "error:Sideload rejected (not a valid .pbw, or no watch connected)"
        }
    }

    override fun StoreSources(): List<String> = storeService.sources()

    override fun SearchStore(type: String, query: String, platform: String, limit: Int, offset: Int): String =
        storeCall("SearchStore") { storeService.search(type, query, platform, limit, offset) }

    override fun StoreDetails(ref: String, platform: String): String =
        storeCall("StoreDetails") { storeService.details(ref, platform) }

    override fun StoreImage(url: String): String = storeCall("StoreImage") { storeService.image(url) }

    override fun InstallStoreApp(refs: List<String>): String = storeCall("InstallStoreApp") { storeService.install(refs) }

    override fun StoreUpdates(check: Boolean): String = storeCall("StoreUpdates") { storeService.updates(check) }

    /** A store method's answer; an unexpected throw becomes `error:` rather than a D-Bus error. */
    private inline fun storeCall(name: String, block: () -> String): String = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.warn(e) { "$name failed" }
        "error:${e.message ?: "failed"}"
    }

    override fun TaskStatus(kind: String): String =
        WatchTasks.Kind.of(kind)?.let(watchTasks::status) ?: "error:unknown task '$kind'"

    /** Start a screenshot, logs or core-dump task writing to [path] (empty: the daemon's pick). */
    private fun startTransfer(kind: WatchTasks.Kind, path: String, running: String, work: suspend (java.io.File) -> String): String {
        log.info { "${kind.token}: ${path.ifEmpty { "(default path)" }}" }
        if (libPebbleRef.connectedDevice<CommonConnectedDevice>() == null) return "notready:No watch connected"
        val out = WatchTasks.outputFile(kind, path) ?: return "error:The path must be absolute: $path"
        return watchTasks.start(kind, running) { work(out) }
    }

    override fun SideloadFirmware(path: String): String {
        log.info { "SideloadFirmware: $path" }
        return firmwareControl.sideload(path)
    }

    override fun FirmwareStatus(): String = firmwareControl.status()

    override fun CheckFirmware(): String = checkFirmware(force = false)

    override fun CheckFirmwareForce(): String = checkFirmware(force = true)

    private fun checkFirmware(force: Boolean): String = try {
        runBlocking { firmwareControl.check(force) }
    } catch (e: Exception) {
        log.warn(e) { "CheckFirmware failed" }
        "error:${e.message ?: "firmware check failed"}"
    }

    override fun UpdateFirmware(): String = try {
        runBlocking { firmwareControl.update() }
    } catch (e: Exception) {
        log.warn(e) { "UpdateFirmware failed" }
        "error:${e.message ?: "firmware update failed"}"
    }

    override fun SideloadLanguage(path: String): String {
        log.info { "SideloadLanguage: $path" }
        return languageControl.sideload(path)
    }

    override fun ListLanguages(): List<String> = languageControl.list()

    override fun InstallLanguage(query: String): String {
        log.info { "InstallLanguage: '$query'" }
        return languageControl.install(query)
    }

    override fun AddLanguage(query: String): String {
        log.info { "AddLanguage: '$query'" }
        return languageControl.add(query)
    }

    override fun LanguageStatus(): String = languageControl.status()

    override fun LanguagePacks(): String = languageControl.packs()

    override fun UseLanguage(pack: String): String {
        log.info { "UseLanguage: '$pack'" }
        return languageControl.use(pack)
    }

    override fun RemoveLanguage(pack: String): String {
        log.info { "RemoveLanguage: '$pack'" }
        return languageControl.remove(pack)
    }

    override fun TakeScreenshot(path: String): String =
        startTransfer(WatchTasks.Kind.SCREENSHOT, path, "Capturing the watch screen", screenshotControl::capture)

    override fun VoiceStatus(): String = voiceControl.status()
    override fun VoiceModels(): List<String> = voiceControl.models.records()
    override fun VoiceDownloadModel(id: String): String = voiceControl.download(id)
    override fun VoiceCancelDownload(): String = voiceControl.models.cancelDownload()
    override fun VoiceRemoveModel(id: String): String = voiceControl.models.remove(id)

    override fun Transcribe(path: String): String {
        log.info { "Transcribe: $path" }
        return voiceControl.transcribeBlocking(path)
    }

    override fun TtsStatus(): String = ttsService.status()
    override fun Speak(text: String): String = ttsService.speak(text)
    override fun StopSpeaking(): String = ttsService.stop()

    override fun GatherLogs(path: String): String =
        startTransfer(WatchTasks.Kind.LOGS, path, "Reading the watch's logs", logsControl::gatherLogs)

    override fun GetCoreDump(path: String): String =
        startTransfer(WatchTasks.Kind.COREDUMP, path, "Reading the watch's core dump", logsControl::getCoreDump)

    override fun Battery(): String {
        val lp = libPebbleRef.get() ?: return "notready:libPebble not ready"
        val dev = lp.watchesNow().filterIsInstance<ConnectedPebbleDevice>().firstOrNull()
            ?: return "notready:No watch connected"
        val level = dev.batteryLevel ?: return "unknown:${dev.displayName()}"
        return "ok:${dev.displayName()}\t$level"
    }

    override fun BatteryHistory(watch: String, sinceEpoch: Long): String {
        val hb = heartbeatStoreRef.get()
        val gatt = batteryStoreRef.get()
        if (hb == null && gatt == null) return "notready:battery history disabled"
        val (name, serial) = resolveWatch(watch)
        // Heartbeat is the source of truth when it has decoded data for this watch; else GATT fallback.
        val points = if (serial != null && hb?.hasData(serial) == true) hb.history(serial, sinceEpoch)
        else gatt?.history(name.ifBlank { watch }, sinceEpoch) ?: emptyList()
        val body = points.joinToString("\n") {
            "${it.ts}\t${fmtNum(it.level)}\t${it.source}\t${it.voltage?.let { v -> String.format(Locale.ROOT, "%.3f", v) } ?: ""}"
        }
        return "ok:$body"
    }

    override fun BatteryInsights(watch: String): String {
        val hb = heartbeatStoreRef.get()
        val gatt = batteryStoreRef.get()
        if (hb == null && gatt == null) return "notready:battery insights disabled"
        val (name, serial) = resolveWatch(watch)
        val label = name.ifBlank { watch.ifBlank { "watch" } }
        val ins = (if (serial != null) hb?.insights(serial) else null)
            ?: gatt?.insights(name.ifBlank { watch })
            ?: return "unknown:$label"
        val volt = ins.voltage?.let { String.format(Locale.ROOT, "%.3f", it) } ?: ""
        return "ok:$label\t${fmtNum(ins.level)}\t${if (ins.charging) 1 else 0}\t${String.format(Locale.ROOT, "%.2f", ins.dischargePerHour)}\t" +
            "${fmtHours(ins.hoursRemaining)}\t${ins.chargeSessions7d}\t${ins.lastChargedEpoch}\t" +
            "${fmtNum(ins.min24h)}\t${fmtNum(ins.max24h)}\t${ins.sampleCount}\t$volt\t${ins.source}"
    }

    override fun BatteryActivity(watch: String, sinceEpoch: Long): String {
        val hb = heartbeatStoreRef.get()
        val gatt = batteryStoreRef.get()
        if (hb == null && gatt == null) return "notready:battery capture disabled"
        val (name, serial) = resolveWatch(watch)
        // Heartbeat is the source of truth when it has decoded data (firmware drop + notif counters);
        // else derive per-sample drops from the GATT level series (no notification counters there).
        val rows: List<BatteryActivityRow> = if (serial != null && hb?.hasData(serial) == true) {
            val acts = hb.activity(serial, sinceEpoch)
            acts.mapIndexed { i, a ->
                val drop = a.socDropPct ?: (if (i > 0) (acts[i - 1].socPct - a.socPct).coerceAtLeast(0.0) else 0.0)
                BatteryActivityRow(a.ts, drop, a.notifCount, a.notifDndCount)
            }
        } else {
            val pts = gatt?.history(name.ifBlank { watch }, sinceEpoch).orEmpty()
            pts.mapIndexed { i, p ->
                val drop = if (i > 0) (pts[i - 1].level - p.level).coerceAtLeast(0.0) else 0.0
                BatteryActivityRow(p.ts, drop, 0, 0)
            }
        }
        val body = rows.joinToString("\n") { "${it.ts}\t${String.format(Locale.ROOT, "%.2f", it.drop)}\t${it.notif}\t${it.notifDnd}" }
        return "ok:$body"
    }

    override fun BatteryPower(watch: String, sinceEpoch: Long): String {
        val hb = heartbeatStoreRef.get() ?: return "notready:battery capture disabled"
        val (_, serial) = resolveWatch(watch)
        // Power attribution comes only from the analytics heartbeat; a GATT-only watch has no breakdown.
        if (serial == null || !hb.hasData(serial)) return "ok:"
        val body = hb.power(serial, sinceEpoch).joinToString("\n") {
            "${it.category}\t${String.format(Locale.ROOT, "%.3f", it.estDrainPct)}\t" +
                String.format(Locale.ROOT, "%.1f", it.sharePct)
        }
        return "ok:$body"
    }

    override fun BatteryWatchfaces(watch: String, sinceEpoch: Long): String {
        val hb = heartbeatStoreRef.get() ?: return "notready:battery capture disabled"
        val (name, serial) = resolveWatch(watch)
        // Only a connected watch resolves: say so, rather than an empty ok: that reads as old firmware.
        serial ?: return "unknown:${name.ifBlank { watch.ifBlank { "watch" } }}"
        if (!hb.hasData(serial)) return "ok:"
        val body = hb.watchfaces(serial, sinceEpoch).joinToString("\n") {
            // The name is watch-authored: tabs/newlines would corrupt the record framing.
            val face = it.name?.replace('\t', ' ')?.replace('\n', ' ') ?: ""
            // Rounded down, so a face marked few (under six hours) never reads 6.0.
            val hours = floor(it.hours * 10) / 10
            "${it.uuid}\t$face\t${String.format(Locale.ROOT, "%.1f", hours)}\t" +
                "${String.format(Locale.ROOT, "%.2f", it.dropPerHour)}\t${it.lastSeen}\t" +
                "${if (it.few) 1 else 0}\t${if (it.current) 1 else 0}"
        }
        return "ok:$body"
    }

    override fun HeartbeatInfo(watch: String): String {
        val hb = heartbeatStoreRef.get() ?: return "notready:battery capture disabled"
        val (name, serial) = resolveWatch(watch)
        val label = name.ifBlank { watch.ifBlank { "watch" } }
        val d = (if (serial != null) hb.latestDump(serial) else null) ?: return "unknown:$label"
        return "ok:${d.watchTs}\t${d.rx}\t${d.size}\t${d.version}\t${d.buildId}\t${d.fw}\t" +
            "${if (d.known) 1 else 0}\t${d.metrics.size}"
    }

    override fun HeartbeatMetrics(watch: String): List<String> {
        val hb = heartbeatStoreRef.get() ?: return emptyList()
        val (_, serial) = resolveWatch(watch)
        val d = (if (serial != null) hb.latestDump(serial) else null) ?: return emptyList()
        return d.metrics.map { m ->
            val value = m.value?.let { fmtNum(it) } ?: ""
            // Tabs/newlines would corrupt the record framing; the string metrics are watch-authored.
            val text = m.text?.replace('\t', ' ')?.replace('\n', ' ') ?: ""
            "${m.name}\t$value\t$text\t${m.raw?.toString() ?: ""}"
        }
    }

    private data class BatteryActivityRow(val ts: Long, val drop: Double, val notif: Long, val notifDnd: Long)

    /** Resolve a watch query to `(displayName, serial-or-null)`. Blank query → the single connected
     *  watch. A non-blank query matches a connected watch by exact-then-substring display name; if it
     *  matches none (e.g. querying a disconnected watch's history), the serial is null and the raw query
     *  is used as the GATT-series key. */
    private fun resolveWatch(query: String): Pair<String, String?> {
        val devices = libPebbleRef.get()?.watchesNow()?.filterIsInstance<ConnectedPebbleDevice>().orEmpty()
        val dev = if (query.isBlank()) devices.firstOrNull()
        else devices.firstOrNull { it.displayName().equals(query, ignoreCase = true) }
            ?: devices.firstOrNull { it.displayName().contains(query, ignoreCase = true) }
        return if (dev != null) dev.displayName() to dev.watchInfo.serial else query to null
    }

    /** Integer if whole, else two decimals (heartbeat soc carries fractional centi-percent). Locale.ROOT
     *  so the decimal point is always `.` — these strings are parsed as doubles by the CLI/GUI. */
    private fun fmtNum(d: Double): String =
        if (d == d.toLong().toDouble()) d.toLong().toString() else String.format(Locale.ROOT, "%.2f", d)

    /** Hours-remaining for the wire: empty when unknown/charging (-1), else one decimal. */
    private fun fmtHours(h: Double): String = if (h < 0) "" else String.format(Locale.ROOT, "%.1f", h)

    override fun SyncHealth(): String {
        val lp = libPebbleRef.get() ?: return "notready:libPebble not ready"
        val dev = lp.watchesNow().filterIsInstance<ConnectedPebbleDevice>().firstOrNull()
            ?: return "notready:No watch connected"
        // Full sync: ask the watch to replay ALL stored history, not just data newer than our latest
        // timestamp. Incremental (the on-connect path) keys off healthDao.getLatestTimestamp(), so once
        // today's step/HR minute samples land, the watermark sits at "now" and incremental never reaches
        // back to last night's sleep overlays we missed (e.g. recorded while paired to another phone).
        // An explicit "sync" is the user asking to backfill, so request everything; the processor upserts.
        // Fire-and-forget: the watch streams data back asynchronously (ingested into the DB by
        // libpebble3), which fires healthDataUpdated → the exporter re-projects. Re-project once now too
        // so any data already in the DB is written even if this sync turns up nothing new.
        log.info { "Full health sync requested from ${dev.displayName()} (replay all watch-retained history)" }
        lp.requestHealthData(fullSync = true)
        healthExporterRef.get()?.let { exporter -> scope.launch { exporter.exportNow() } }
        return "ok:Requested full health sync from ${dev.displayName()}"
    }

    override fun HeartRate(): String {
        val lp = libPebbleRef.get() ?: return "notready:libPebble not ready"
        // Read-only DB lookup (the latest non-zero HR sample), so it works whether or not a watch is
        // currently connected — the samples persist after the connect-time health.sync ingests them.
        val hr = runBlocking { lp.getLatestHeartRateReading() } ?: return "none:"
        return "ok:${hr.bpm}\t${hr.timestampEpochSec}"
    }

    override fun GetHealthProfile(): List<String> {
        val lp = libPebbleRef.get() ?: return emptyList()
        val s = try {
            runBlocking { lp.healthSettings.first() }
        } catch (e: Exception) {
            log.warn(e) { "healthSettings read failed" }
            return emptyList()
        }
        return healthProfileRecords(s, connectedFirmwareTags(lp), spo2Gate = spo2GateNow(lp))
    }

    /** [spo2Gate] for the connected watch, else the most recently connected one (empty with none known). */
    private fun spo2GateNow(lp: LibPebble): String {
        val known = lp.watchesNow().filterIsInstance<KnownPebbleDevice>()
        val watch = known.firstOrNull { it is ConnectedPebbleDevice } ?: known.maxByOrNull { it.lastConnected }
            ?: return ""
        return spo2Gate(watch.color, watch.runningFwVersion)
    }

    /** Each connected watch's display name → its running firmware tag, for the health-profile gates. */
    private fun connectedFirmwareTags(lp: LibPebble): Map<String, String> =
        lp.watchesNow().filterIsInstance<ConnectedPebbleDevice>()
            .associate { it.displayName() to it.watchInfo.runningFwVersion.stringVersion }

    override fun SetHealthProfile(key: String, value: String): String {
        val lp = libPebbleRef.get() ?: return "notready:libPebble not ready"
        val cur = try {
            runBlocking { lp.healthSettings.first() }
        } catch (e: Exception) {
            return "error:${e.message ?: "could not read health settings"}"
        }
        val v = value.trim()
        val next = applyHealthProfileKey(cur, key, v).getOrElse { return "error:${it.message}" }
        healthProfileRefusal(cur, next, connectedFirmwareTags(lp))?.let { return "error:$it" }
        return try {
            // Stored before the reply, so the GUI's re-read right after shows the new values, the
            // birth year's age and heart rate zones included (updateHealthSettings only queues it).
            runBlocking { lp.saveHealthSettings(next) }
            log.info { "Health profile: set $key = $v" }
            // SpO2 is stored whatever the watch; say when it won't take it (the record waits in libpebble3).
            val gate = if (key.trim().lowercase().startsWith("spo2")) spo2GateNow(lp) else ""
            if (gate.isNotEmpty()) "ok:Set $key = $v (stored, but SpO2 $gate)"
            else "ok:Set $key = $v (synced to the watch when connected)"
        } catch (e: Exception) {
            log.warn(e) { "saveHealthSettings failed" }
            "error:${e.message ?: "update failed"}"
        }
    }

    override fun GetHealthSummary(periodType: String, offset: Int): String {
        val lp = libPebbleRef.get() ?: return "notready:libPebble not ready"
        return runBlocking {
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            val win = healthWindow(periodType, offset, today, zone)
            val isDay = isDayPeriod(periodType)

            // Movement (libpebble3 stores cm + gram-calories; convert as the Core app does). For a
            // multi-day period the distance/cal/active tiles show the per-day average (= the day's
            // own total when `day`, since daysWithData = 1 then).
            val move = lp.getTotalHealthData(win.start, win.end)
            val daysWithData = lp.getDailyAggregates(win.start, win.end)
                .count { (it.steps ?: 0L) > 0L }.coerceAtLeast(1)
            val stepsTotal = (move?.steps ?: 0L).toInt()
            val stepsAvgPerDay = stepsTotal / daysWithData
            val distanceKm = String.format(Locale.ROOT, "%.1f",
                (move?.distanceCm ?: 0L) / 100.0 / 1000.0 / daysWithData)
            val kcal = ((move?.activeGramCalories ?: 0L) / 1000L / daysWithData).toInt()
            val activeMin = ((move?.activeMinutes ?: 0L) / daysWithData).toInt()
            // Typical daily steps = each day's weekday typical (getTypicalSteps is hourly → sum), averaged.
            // getTypicalSteps depends only on the weekday (it scans ~49 days each call), so memoize per
            // weekday — a month window has ≤7 distinct weekdays, not ~30 redundant DB scans.
            val typByDow = HashMap<Int, Long>()
            for (dow in win.days.map { it.dayOfWeek.ordinal }.distinct())
                typByDow[dow] = lp.getTypicalSteps(dow).sum()
            val typicals = win.days.mapNotNull { typByDow[it.dayOfWeek.ordinal]?.toInt()?.takeIf { t -> t > 0 } }
            val stepsTypical = if (typicals.isEmpty()) 0 else typicals.sum() / typicals.size

            // Sleep per night across the window. For `day` we report that night; for a period the
            // avg/night (light = total − deep; Pebble has no REM). bedtime/wakeup only for `day`.
            // For the Today card, fall back to the most recent recorded night when today has none yet
            // (see resolveSleepDay) so the launch view isn't perpetually empty; the GUI dates it. The
            // resolved night is reused for the sleep-derived resting HR below so the two always agree.
            val daySleepStart = if (isDay) resolveSleepDay(lp, offset, today, zone).atStartOfDay(zone).toEpochSecond()
                                else win.start
            val sleepTotalMin: Int; val sleepDeepMin: Int; val sleepBedtime: Long; val sleepWakeup: Long
            if (isDay) {
                val s = lp.getDailySleepSession(daySleepStart)?.takeIf { it.totalSleep > 0L }
                sleepTotalMin = ((s?.totalSleep ?: 0L) / 60L).toInt()
                sleepDeepMin = ((s?.deepSleep ?: 0L) / 60L).toInt()
                sleepBedtime = s?.firstStart ?: 0L
                sleepWakeup = s?.lastEnd ?: 0L
            } else {
                val nights = win.days.mapNotNull { lp.getDailySleepSession(it.atStartOfDay(zone).toEpochSecond()) }
                    .filter { it.totalSleep > 0L }
                val n = nights.size.coerceAtLeast(1)
                sleepTotalMin = (nights.sumOf { it.totalSleep } / 60L / n).toInt()
                sleepDeepMin = (nights.sumOf { it.deepSleep } / 60L / n).toInt()
                sleepBedtime = 0L; sleepWakeup = 0L
            }
            val sleepLightMin = (sleepTotalMin - sleepDeepMin).coerceAtLeast(0)
            val sleepTypicalMin = (lp.getTypicalSleepSeconds() / 60L).toInt()

            // Heart rate. avg over the window; for `day` also resting (sleep-derived), the live "now",
            // and the day's min/max. For a period min/max/now are 0 (the GUI shows the avg only).
            val hrAvg = lp.getAverageHeartRate(win.start, win.end)?.roundToInt() ?: 0
            val hrResting: Int; val hrCurrent: Int; val hrMin: Int; val hrMax: Int
            if (isDay) {
                hrResting = lp.getRestingHeartRate(daySleepStart) ?: 0
                hrCurrent = lp.getLatestHeartRateReading()?.bpm ?: 0
                val dayHr = lp.getHealthDataForRange(win.start, win.end).map { it.heartRate }.filter { it > 0 }
                hrMin = dayHr.minOrNull() ?: 0
                hrMax = dayHr.maxOrNull() ?: 0
            } else {
                hrResting = win.days.reversed()
                    .firstNotNullOfOrNull { lp.getRestingHeartRate(it.atStartOfDay(zone).toEpochSecond()) } ?: 0
                hrCurrent = 0; hrMin = 0; hrMax = 0
            }
            val hrAvailable = if (hrIsAvailable(lp, win.start, win.end)) "yes" else "no"
            val lastSync = relAge(lp.getLatestTimestamp() ?: 0L)

            "ok:" + listOf(
                stepsTotal, stepsAvgPerDay, stepsTypical, distanceKm, kcal, activeMin,
                sleepTotalMin, sleepDeepMin, sleepLightMin, sleepTypicalMin, sleepBedtime, sleepWakeup,
                hrAvg, hrResting, hrCurrent, hrMin, hrMax, hrAvailable, daysWithData, lastSync,
            ).joinToString("\t")
        }
    }

    override fun GetHealthSeries(metric: String, periodType: String, offset: Int): List<String> {
        val lp = libPebbleRef.get() ?: return emptyList()
        val zone = ZoneId.systemDefault()
        return runBlocking { healthSeries(lp, metric, periodType, offset, LocalDate.now(zone), zone) }
    }

    /** Whether to surface heart-rate UI: the connected watch has an HRM, or there's stored HR data.
     *  Shared by [GetHealthSummary] and [GetHealthSeries] so the summary flag and the series never disagree. */
    private suspend fun hrIsAvailable(lp: LibPebble, dayStart: Long, dayEnd: Long): Boolean {
        val color = lp.watchesNow().filterIsInstance<ConnectedPebbleDevice>().firstOrNull()?.watchInfo?.color
        if (color != null && color.supportsHrm()) return true
        return lp.getAverageHeartRate(dayStart, dayEnd) != null || lp.getLatestHeartRateReading() != null
    }

    override fun WatchInfoText(): String = logsControl.watchInfoText()

    override fun FactoryReset(): String {
        log.info { "FactoryReset requested" }
        return debugControl.factoryReset()
    }

    override fun ResetIntoRecovery(): String {
        log.info { "ResetIntoRecovery requested" }
        return debugControl.resetIntoRecovery()
    }

    override fun Ping(): String = debugControl.ping()

    override fun ForceCoreDump(): String {
        log.info { "ForceCoreDump requested" }
        return debugControl.forceCoreDump()
    }

    override fun StartDevConnection(): String {
        log.info { "StartDevConnection requested" }
        return developerControl.start()
    }

    override fun StopDevConnection(): String {
        log.info { "StopDevConnection requested" }
        return developerControl.stop()
    }

    override fun DevConnectionStatus(): String = developerControl.status()

    override fun NotifList(): List<String> =
        notificationAppsControl?.list() ?: emptyList()

    override fun NotifSetMute(query: String, spec: String): String =
        notificationAppsControl?.setMute(query, spec)
            ?: "error:Per-app notifications are disabled (set notification.per_app = true)"

    override fun NotifSetMuteAll(spec: String): String = globalMute.set(spec)

    override fun NotifMuteAllStatus(): String =
        globalMute.mutedUntil()?.let { "muted:${it.epochSeconds}" } ?: "none:"

    override fun ListChatMutes(): List<String> = chatMutes.list()

    override fun UnmuteChat(key: String): String = chatMutes.unmute(key)

    override fun NotifSetStyle(query: String, color: String, icon: String, vibe: String): String =
        notificationAppsControl?.setStyle(query, color, icon, vibe)
            ?: "error:Per-app notifications are disabled (set notification.per_app = true)"

    override fun NotifStyleChoices(): List<String> =
        notifStyleChoices(runCatching { runBlocking { vibePatterns.custom() } }.getOrDefault(emptyMap()))

    override fun NotifSetVibePattern(name: String, pattern: String): String = try {
        runBlocking { vibePatterns.set(name, pattern) }
    } catch (e: Exception) {
        log.warn(e) { "NotifSetVibePattern failed" }
        "error:${e.message ?: "failed"}"
    }

    override fun NotifVibeTest(spec: String): String {
        val lp = libPebbleRef.get() ?: return "notready:libPebble not ready"
        val dev = lp.watchesNow().filterIsInstance<ConnectedPebbleDevice>().firstOrNull()
            ?: return "notready:No watch connected"
        val reset = spec.trim().lowercase() in STYLE_RESET_WORDS
        val custom = runBlocking { vibePatterns.custom() }
        val name = if (reset) null else normalizeVibe(spec, custom)
            ?: return "error:Unknown vibration '${spec.trim()}' (stoandl notif styles lists them)"
        val pattern = name?.let { perAppVibe(it, custom) }
        if (pattern != null && ProtocolCapsFlag.SupportsCustomVibePatterns !in dev.capabilities) {
            return "error:${dev.displayName()} runs firmware ${dev.runningFwVersion}, which buzzes only its own default (custom vibrations need 4.9.97 or newer)"
        }
        return try {
            runBlocking { lp.sendNotification(vibeTestNotification(name ?: "Watch default", pattern)) }
            "ok:Buzzing ${name ?: "the watch's default"} on ${dev.displayName()} (silent while Quiet Time is on)"
        } catch (e: Exception) {
            log.warn(e) { "NotifVibeTest failed" }
            "error:${e.message ?: "send failed"}"
        }
    }

    override fun NotifSetAppName(query: String, placement: String): String =
        notificationAppsControl?.setAppName(query, placement)
            ?: "error:Per-app notifications are disabled (set notification.per_app = true)"

    override fun NotifSetImages(query: String, mode: String): String =
        notificationAppsControl?.setImages(query, mode)
            ?: "error:Per-app notifications are disabled (set notification.per_app = true)"

    override fun SendTestNotification(title: String, body: String): String {
        libPebbleRef.get() ?: return "notready:libPebble not ready"
        val t = title.ifBlank { "Test notification" }
        return try {
            val id = runBlocking {
                watchNotifier.push(
                    // Urgent: a test the user just asked for arrives even with only_when_locked on.
                    NotifRequest(appName = "stoandl", title = t, body = body, urgent = true),
                    ownerId = "desktop", ownerToken = null,
                )
            }
            if (id != null) "ok:Sent test notification to the watch"
            else "error:Not delivered (no watch connected, or dropped by mute/filter)"
        } catch (e: Exception) {
            log.warn(e) { "SendTestNotification failed" }
            "error:${e.message ?: "send failed"}"
        }
    }

    override fun MusicStatus(): String {
        val mc = musicControl() ?: return "notready:Music control is off"
        val st = mc.playbackState.value ?: return "none:"
        val playing = st.playbackState == PlaybackState.Playing || st.playbackState == PlaybackState.Buffering
        val player = st.playerInfo?.name?.takeIf { it.isNotBlank() } ?: "player"
        val t = st.currentTrack
        val track = if (t != null)
            listOfNotNull(t.title?.takeIf { it.isNotBlank() }, t.artist?.takeIf { it.isNotBlank() }).joinToString(" — ")
        else ""
        return "ok:${if (playing) "playing" else "paused"}\t$player\t$track"
    }

    override fun ExtList(): List<String> = extensionManager.list()
    override fun ExtInstall(path: String): String = extensionManager.install(path)
    override fun ExtUninstall(name: String, keepConfig: Boolean): String = extensionManager.uninstall(name, keepConfig)
    override fun ExtEnable(name: String): String = extensionManager.enable(name)
    override fun ExtDisable(name: String): String = extensionManager.disable(name)
    override fun ExtRestart(name: String): String = extensionManager.restart(name)
    override fun ExtGetConfig(name: String): String = extensionManager.getConfig(name)
    override fun ExtSetConfig(name: String, payloadJson: String): String =
        extensionManager.setConfig(name, payloadJson)
    override fun ExtConfigSchema(name: String): String = extensionManager.configSchema(name)

    override fun PluginList(): List<String> = pluginControl.list()
    override fun PluginRead(category: String, item: String, plugin: String): String = pluginControl.read(category, item, plugin)
    override fun PluginInvoke(plugin: String, action: String, argsJson: String): String = pluginControl.invoke(plugin, action, argsJson)
    override fun PermPending(): List<String> = pluginControl.pending()

    override fun PermList(app: String): List<String> {
        val lp = libPebbleRef.get() ?: return emptyList()
        val hit = resolve(lp, app).singleOrNull() ?: return emptyList()
        return pluginControl.permissions(hit.properties.id)
    }

    override fun AppDataUsage(days: Int): List<String> = pluginControl.dataUsage(days)

    override fun PluginActionLog(app: String): List<String> {
        if (app.isBlank()) return pluginControl.actionLog(null)
        val lp = libPebbleRef.get() ?: return emptyList()
        // A uuid needn't be installed: its log outlives the app.
        val uuid = resolve(lp, app).singleOrNull()?.properties?.id ?: runCatching { Uuid.parse(app) }.getOrNull()
            ?: return emptyList()
        return pluginControl.actionLog(uuid)
    }

    override fun PermSet(app: String, key: String, decision: String): String {
        val lp = libPebbleRef.get() ?: return "notready:no watch daemon state yet"
        val hits = resolve(lp, app)
        return when (hits.size) {
            0 -> "notfound:no app matching '$app'"
            1 -> pluginControl.set(hits[0].properties.id, key, decision)
            else -> "ambiguous:${hits.joinToString(", ") { it.properties.title }}"
        }
    }

    override fun ListApps(): List<String> {
        val lp = libPebbleRef.get() ?: return emptyList()
        val active = lp.activeWatchface.value?.properties?.id
        return allApps(lp).map { w ->
            val p = w.properties
            listOf(p.id.toString(), p.type.code, p.order.toString(), appFlags(w, active), p.title, p.developerName, p.version ?: "", storeColumn(w))
                .joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') }
        }
    }

    override fun GetAppIcon(uuid: String): String {
        // libPebble readiness gates this only so a too-early GUI call reports notready rather than
        // none (the icon cache itself is a pure disk read, independent of a connected watch).
        libPebbleRef.get() ?: return "notready:libPebble not ready"
        return try {
            val path = appIconExtractor.iconPngPath(uuid.trim()) ?: return "none:"
            "ok:$path"
        } catch (e: Exception) {
            log.warn(e) { "GetAppIcon($uuid) failed" }
            "error:${e.message ?: "icon extraction failed"}"
        }
    }

    override fun LaunchApp(query: String): String {
        val lp = libPebbleRef.get() ?: return "notready:libPebble not ready"
        val app = when (val pick = pickApp(allApps(lp), query)) {
            is AppPick.Refused -> return pick.answer
            is AppPick.One -> pick.app
        }
        log.info { "LaunchApp: ${app.properties.title} (${app.properties.id})" }
        return try {
            val watches = lp.watchesNow().filterIsInstance<ConnectedPebbleDevice>()
            runBlocking { lp.launchApp(app.properties.id) }
            val confirmed = launchConfirmed(app.properties.id, watches)
            if (!confirmed) log.warn { "LaunchApp: the watch didn't confirm ${app.properties.title}" }
            launchAnswer(app.properties.title, confirmed)
        } catch (e: Exception) {
            log.warn(e) { "LaunchApp(${app.properties.id}) failed" }
            "error:${e.message ?: "launch failed"}"
        }
    }

    override fun RemoveApp(query: String): String {
        val lp = libPebbleRef.get() ?: return "notready:libPebble not ready"
        val app = when (val pick = pickApp(allApps(lp), query)) {
            is AppPick.Refused -> return pick.answer
            is AppPick.One -> pick.app
        }
        if (app is LockerWrapper.SystemApp) {
            return "error:Refusing to remove system app ${app.properties.title}"
        }
        log.info { "RemoveApp: ${app.properties.title} (${app.properties.id})" }
        return try {
            val ok = runBlocking { lp.removeApp(app.properties.id) }
            if (ok) "ok:Removed ${app.properties.title}"
            else "error:Failed to remove ${app.properties.title}"
        } catch (e: Exception) {
            log.warn(e) { "RemoveApp(${app.properties.id}) failed" }
            "error:${e.message ?: "remove failed"}"
        }
    }

    override fun RunningApp(): String {
        val lp = libPebbleRef.get() ?: return "notready:libPebble not ready"
        val dev = lp.watchesNow().filterIsInstance<ConnectedPebbleDevice>().firstOrNull()
            ?: return "notready:No watch connected"
        val uuid = dev.runningApp.value ?: return "none:"
        val title = allApps(lp).firstOrNull { it.properties.id == uuid }?.properties?.title ?: "(unknown)"
        return "ok:$title\t$uuid"
    }

    override fun SetAppOrder(query: String, order: Int): String {
        val lp = libPebbleRef.get() ?: return "notready:libPebble not ready"
        if (order < 0) return "error:Order must be ≥ 0"
        val app = when (val pick = pickApp(allApps(lp), query)) {
            is AppPick.Refused -> return pick.answer
            is AppPick.One -> pick.app
        }
        return try {
            runBlocking { lp.setAppOrder(app.properties.id, order) }
            log.info { "SetAppOrder: ${app.properties.title} → $order" }
            "ok:Moved ${app.properties.title} to position $order"
        } catch (e: Exception) {
            log.warn(e) { "SetAppOrder(${app.properties.id}, $order) failed" }
            "error:${e.message ?: "reorder failed"}"
        }
    }

    override fun SetAppHidden(query: String, hidden: Boolean): String {
        val lp = libPebbleRef.get() ?: return "notready:libPebble not ready"
        val app = when (val pick = pickApp(allApps(lp), query)) {
            is AppPick.Refused -> return pick.answer
            is AppPick.One -> pick.app
        }
        val step = launcherVisibility(app, hidden)
        if (!step.apply) return step.answer
        return try {
            runBlocking { lp.setAppHiddenInLauncher(app.properties.id, hidden) }
            log.info { "SetAppHidden: ${app.properties.title} (${app.properties.id}) → hidden=$hidden" }
            step.answer
        } catch (e: Exception) {
            log.warn(e) { "SetAppHidden(${app.properties.id}, $hidden) failed" }
            "error:${e.message ?: "failed"}"
        }
    }

    override fun RestoreSystemAppOrder(): String {
        val lp = libPebbleRef.get() ?: return "notready:libPebble not ready"
        return try {
            lp.restoreSystemAppOrder()
            log.info { "RestoreSystemAppOrder requested" }
            "ok:Restored system apps to their default order"
        } catch (e: Exception) {
            log.warn(e) { "restoreSystemAppOrder failed" }
            "error:${e.message ?: "restore failed"}"
        }
    }

    private val configPages = ConfigPageServer(scope)

    override fun OpenConfig(app: String): String {
        val lp = libPebbleRef.get() ?: run {
            log.warn { "OpenConfig($app): libPebble not ready" }
            return ""
        }
        // Run the whole flow (launch-if-needed → await bridge → request URL) in the integration
        // scope so coroutine exceptions never reach the D-Bus thread.
        val future = java.util.concurrent.CompletableFuture<String>()
        scope.launch {
            try {
                future.complete(resolveConfigUrl(lp, app))
            } catch (e: Throwable) {
                log.warn(e) { "OpenConfig($app) failed: ${e.message}" }
                future.complete("")
            }
        }
        return try {
            // Bounded so the daemon always replies inside the D-Bus reply window (resolveConfigUrl's waits
            // share a deadline inside this).
            future.get(20, java.util.concurrent.TimeUnit.SECONDS)
        } catch (e: Exception) {
            log.warn(e) { "OpenConfig($app) future timed out" }
            ""
        }
    }

    /** Find the running PKJS session for [app], or — if it isn't running — launch the matching
     *  configurable locker app and wait for its bridge to come up, then serve its config page through
     *  [configPages] and return the local URL. Returns "" (no config page) on any miss: not found,
     *  ambiguous, not configurable, launch/bridge timeout, or URL timeout. */
    private suspend fun resolveConfigUrl(lp: LibPebble, app: String): String {
        // One deadline for the launch, the bridge and the URL, inside OpenConfig's 20 s: a launch that runs
        // to libpebble3's 10 s limit (an unacked one, or a slow fetch of an app not on the watch) still
        // leaves the bridge a real window, and the URL keeps at least CONFIG_URL_RESERVE_MS.
        val deadline = TimeSource.Monotonic.markNow() + CONFIG_DEADLINE_MS.milliseconds
        fun msLeft() = (-deadline.elapsedNow()).inWholeMilliseconds
        resolveSettingsPage(lp, app)?.let { return it }
        var pkjsApp = findPkjsApp(app)
        if (pkjsApp == null) {
            if (app.isEmpty()) {
                log.warn { "OpenConfig: no PKJS app running and no app specified" }
                return ""
            }
            // Only configurable watchapps/watchfaces have a config page worth launching for.
            val candidates = resolve(lp, app)
                .filterIsInstance<LockerWrapper.NormalApp>()
                .filter { it.configurable }
            val target = when {
                candidates.isEmpty() -> {
                    log.warn { "OpenConfig: no configurable app matching '$app'" }
                    return ""
                }
                candidates.size > 1 -> {
                    log.warn { "OpenConfig: '$app' is ambiguous: ${candidates.joinToString { it.properties.title }}" }
                    return ""
                }
                else -> candidates.first()
            }
            log.info { "OpenConfig: ${target.properties.title} not running — launching it for its config page" }
            val watches = lp.watchesNow().filterIsInstance<ConnectedPebbleDevice>()
            lp.launchApp(target.properties.id)
            if (!launchConfirmed(target.properties.id, watches)) {
                log.warn { "OpenConfig: the watch didn't confirm ${target.properties.title}'s launch; waiting for its bridge anyway" }
            }
            pkjsApp = awaitPkjsApp(target.properties.id, (msLeft() - CONFIG_URL_RESERVE_MS).coerceAtLeast(500))
            if (pkjsApp == null) {
                log.warn { "OpenConfig: PKJS bridge for ${target.properties.title} didn't come up in time" }
                return ""
            }
        }
        if (!pkjsApp.lockerEntry.configurable) {
            log.warn { "OpenConfig: ${pkjsApp.appInfo.shortName} is not configurable" }
            return ""
        }
        val name = pkjsApp.appInfo.shortName
        log.info { "OpenConfig: requesting config URL from $name" }
        val url = withTimeoutOrNull(msLeft().coerceIn(500, 9_000)) { pkjsApp.requestConfigurationUrl() }
        if (url == null) {
            log.warn { "OpenConfig: timed out waiting for URL from $name" }
            return ""
        }
        log.info { "OpenConfig: got ${describeConfigUrl(url)}" }
        val uuid = pkjsApp.appInfo.uuid
        return configPages.open(uuid, url, policy = configPagePolicy(lp, Uuid.parse(uuid), name)) { settings ->
            // Deliver to the app's current session: the one that made the URL may have restarted since.
            val sessions = currentPkjsApps().filter { it.appInfo.uuid.equals(uuid, ignoreCase = true) }
            if (sessions.isEmpty()) log.warn { "OpenConfig: $name isn't running any more; its settings were dropped" }
            sessions.forEach { it.triggerOnWebviewClosed(settings) }
        }
    }

    /**
     * A settings page the pbw itself declares (`configPage`: a bundled HTML file or a URL; upstream's v1.15
     * pages, plugins on), which can message the app's PKJS (if it runs) and its plugin while open, and always
     * has the page `Pebble` API (`openUrl`). Needs no running watchapp, so plugin-only apps are configurable too. Null when [app] has none: the PKJS
     * `showConfiguration` flow applies.
     */
    private suspend fun resolveSettingsPage(lp: LibPebble, app: String): String? {
        if (app.isEmpty()) return null
        val entry = resolve(lp, app).singleOrNull() ?: return null
        val uuid = entry.properties.id
        val url = lp.appConfigPageUrl(uuid) ?: return null
        val title = entry.properties.title
        val pkjs = currentPkjsApps().firstOrNull { it.appInfo.uuid.equals(uuid.toString(), ignoreCase = true) }
        val scripts = buildMap {
            pkjs?.let { put("pkjs", ConfigScript(title, it)) }
            lp.configMessageTarget(uuid.toString())?.let { put("plugin", ConfigScript(title, it)) }
        }
        log.info { "OpenConfig: $title has its own settings page (${describeConfigUrl(url)}; scripts: ${scripts.keys.ifEmpty { setOf("none") }.joinToString()})" }
        return configPages.open(uuid.toString(), url, ConfigPageBridge(scripts, scope), configPagePolicy(lp, uuid, title)) { settings ->
            currentPkjsApps().filter { it.appInfo.uuid.equals(uuid.toString(), ignoreCase = true) }
                .forEach { it.triggerOnWebviewClosed(settings) }
        }
    }

    /** What [uuid]'s settings page may load and reach, as libpebble3 decides for the app (any host while
     *  plugins are off). */
    private suspend fun configPagePolicy(lp: LibPebble, uuid: Uuid, name: String) =
        ConfigPagePolicy(name, lp.configPageDomains(uuid), { lp.configPagePermission(uuid, it) }) { lp.mayLoadInConfigPage(uuid, it) }

    /** Every live PKJS session across all connected watches (empty when libPebble isn't ready). */
    private fun currentPkjsApps(): List<PKJSApp> =
        libPebbleRef.get()?.watchesNow()
            ?.filterIsInstance<ConnectedPebbleDevice>()
            ?.flatMap { it.currentCompanionAppSessions.value }?.filterIsInstance<PKJSApp>()
            ?: emptyList()

    /** Poll for the PKJS session of the app with [uuid] (it appears a few seconds after launch, once
     *  the JS bridge initialises), up to [timeoutMs]. */
    private suspend fun awaitPkjsApp(uuid: Uuid, timeoutMs: Long): PKJSApp? = withTimeoutOrNull(timeoutMs) {
        while (true) {
            val match = currentPkjsApps().firstOrNull { it.appInfo.uuid.equals(uuid.toString(), ignoreCase = true) }
            if (match != null) return@withTimeoutOrNull match
            delay(300)
        }
        @Suppress("UNREACHABLE_CODE") null
    }

    override fun FakeCallRing(name: String, number: String): Boolean {
        val calls = callArbiter.get() ?: run {
            log.warn { "FakeCallRing: libPebble not ready" }
            return false
        }
        val cookie = Random.nextUInt()
        val contactName = name.ifEmpty { null }
        log.info { "[fakecall] ringing: name=$name number=$number cookie=$cookie" }
        return calls.update(TEST_CALL, Call.RingingCall(
            contactName = contactName,
            contactNumber = number,
            cookie = cookie,
            onCallEnd = {
                log.info { "[fakecall] watch declined/ended ringing call (cookie=$cookie)" }
                calls.update(TEST_CALL, null)
            },
            onCallAnswer = {
                log.info { "[fakecall] watch answered (cookie=$cookie) → active call" }
                calls.update(TEST_CALL, Call.ActiveCall(
                    contactName = contactName,
                    contactNumber = number,
                    cookie = cookie,
                    onCallEnd = {
                        log.info { "[fakecall] watch ended active call (cookie=$cookie)" }
                        calls.update(TEST_CALL, null)
                    },
                ))
            },
        ))
    }

    override fun FakeCallEnd(): Boolean {
        val calls = callArbiter.get() ?: return false
        log.info { "[fakecall] remote ended call" }
        calls.update(TEST_CALL, null)
        return true
    }

    override fun FindWatch(): Boolean {
        val calls = callArbiter.get() ?: run {
            log.warn { "FindWatch: libPebble not ready" }
            return false
        }
        val cookie = Random.nextUInt()
        log.info { "[findwatch] ringing watch (cookie=$cookie)" }
        // Reuse the incoming-call path: the watch rings continuously like a real call until the
        // user presses a button on the call screen. There is no call to hold, so Answer and
        // Decline both just silence the ring.
        return calls.update(TEST_CALL, Call.RingingCall(
            contactName = "Find My Watch",
            contactNumber = "",
            cookie = cookie,
            onCallEnd = {
                log.info { "[findwatch] watch declined — ring silenced (cookie=$cookie)" }
                calls.update(TEST_CALL, null)
            },
            onCallAnswer = {
                log.info { "[findwatch] watch answered — ring silenced (cookie=$cookie)" }
                calls.update(TEST_CALL, null)
            },
        ))
    }

    override fun FindWatchRinging(): Boolean = callArbiter.get()?.shown?.value == TEST_CALL

    private fun findPkjsApp(query: String): PKJSApp? {
        val apps = currentPkjsApps()
        if (query.isEmpty()) return apps.firstOrNull()
        // Prefer an exact shortName / uuid match before a substring hit, so "whatsapp" doesn't pick a
        // running "whatsapps".
        return apps.firstOrNull {
            it.appInfo.shortName.equals(query, ignoreCase = true) || it.appInfo.uuid.equals(query, ignoreCase = true)
        } ?: apps.firstOrNull { it.appInfo.shortName.contains(query, ignoreCase = true) }
    }

    override fun Pair(): String {
        val lp = libPebbleRef.get() ?: return "error:Daemon not ready"
        // A connected watch doesn't stop it: the window is how a second watch gets paired, and it ends when
        // a watch that wasn't connected at the start comes up (see launchPairingMonitor).
        // NB: 'pair' deliberately does NOT touch existing known watches or their bonds — that would
        // break multi-watch (it'd nuke a second watch that's merely out of range). It just opens the
        // pairing window to discover + pair whatever watch is in pairing mode. To re-pair a specific
        // known-but-broken watch (e.g. one unpaired on the watch), use 'stoandl watch repair <name>', which
        // forgets only that watch first. The broken-bond detector triggers the same targeted recovery
        // automatically + offers a one-tap re-pair notification.
        log.info { "Pairing mode opened (${PAIRING_WINDOW_MS / 1000}s window)" }
        openPairingWindowAndMonitor(lp)
        return "ok:Pairing started"
    }

    // The monitor of the current Pair/Repair window; a new one cancels it (see openPairingWindowAndMonitor).
    private var pairingMonitor: Job? = null

    /** Opens the pairing window and launches the monitor that resolves [pairingState] to `ok:`/`timeout:`
     *  when the watch connects or bonds. Shared by Pair() and Repair() — otherwise Repair would leave
     *  PairStatus() stuck on `pending:` and the CLI would hang until its own timeout even though the
     *  watch re-paired fine.
     *
     *  The monitor owns its window through [pairingResult]: a later Pair/Repair cancels it, and a window
     *  the notification path opened detaches it, so a monitor never closes (or declines a pairing in) a
     *  window it didn't open. Its timeout is wall-clock time, like the gate's and the CLI's: a phone that
     *  sleeps through the window (monotonic time stops) must not keep the monitor alive past it. */
    private fun openPairingWindowAndMonitor(lp: LibPebble, repairing: String? = null) {
        // A pairing window asks for a watch link: a manual disconnect would keep it from ever coming up.
        manualDisconnect.resume()
        // Snapshot the watches as the window opens: which are known (only a watch that isn't, or the one a
        // Repair re-pairs, ends the window by connecting — see PairingWindow.NewWatch), which are bonded (so
        // the bond poll only fires on NEW bonds, BLE and Classic), and which watch holds the goal (it gets
        // the goal back if the window ends without its new watch, see PairingWindow.restoreGoalTo).
        val devices = lp.watchesNow()
        val knownAtOpen = devices.filterIsInstance<KnownPebbleDevice>().map { it.identifier.asString }.toSet()
        val connectedAtOpen = connectedIds(devices).toSet()
        val goalHolderAtOpen = (devices.firstOrNull { it is ConnectedPebbleDevice }
            ?: devices.firstOrNull { it is ConnectingPebbleDevice && it is KnownPebbleDevice })
            ?.identifier?.asString?.takeIf { it != repairing }
        val alreadyBonded = bondedIds(devices)
        val result = CompletableDeferred<String>()
        synchronized(pairingGate) {
            pairingMonitor?.cancel()
            pairingResult.set(result)
            pairingGate.open()
            val deadlineMs = System.currentTimeMillis() + PAIRING_WINDOW_MS + PAIRING_MONITOR_GRACE_MS
            // With Bluetooth off, say so from the start: the scan loop is parked until it comes back (and
            // then withdraws the note). A code the last window left waiting for an answer is this one's
            // to answer.
            pairingState.set(
                pairingConfirmation.pendingCode()?.let { "confirm:$it" }
                    ?: if (btOn()) "pending:" else PAIRING_PAUSED_BT_OFF,
            )
            // Client-initiated pairing → require an explicit ConfirmPairing before bonding (see onPairingConfirm).
            requireConfirm.set(true)
            pairingMonitor = launchPairingMonitor(
                lp, result, alreadyBonded, PairingWindow.NewWatch(knownAtOpen, repairing, connectedAtOpen),
                goalHolderAtOpen, deadlineMs,
            )
        }
    }

    /** The identifiers of [devices] BlueZ reports bonded: BLE (caching the answer) and Classic. Blocking. */
    private fun bondedIds(devices: List<PebbleDevice>, skip: Set<String> = emptySet()): Set<String> =
        devices.mapNotNull { d ->
            val key = d.identifier.asString
            if (key in skip) return@mapNotNull null
            val bonded = when (val id = d.identifier) {
                is PebbleBleIdentifier -> isBonded(id).also { if (it) bondCache[key] = true }
                is PebbleBtClassicIdentifier -> classicBondState(id) == true
                else -> false
            }
            key.takeIf { bonded }
        }.toSet()

    private fun launchPairingMonitor(
        lp: LibPebble,
        result: CompletableDeferred<String>,
        alreadyBonded: Set<String>,
        newWatch: PairingWindow.NewWatch,
        goalHolderAtOpen: String?,
        deadlineMs: Long,
    ): Job = scope.launch {
        // Fast path: detect full connection via StateFlow collection — of the window's new watch, so a known
        // watch kept connected or coming back meanwhile doesn't end a second watch's pairing. Not while the
        // user is still comparing a code: that is a new watch pairing, and the window's end declines it.
        val connectedJob = launch {
            lp.watches.first { devices ->
                newWatch.connected(connectedIds(devices)) && !pairingState.get().startsWith("confirm:")
            }
            result.complete("ok:Paired and connected")
        }
        // Bond-poll path: detect bonding every 2 s so we return as soon as the bond completes (BLE or
        // Classic), even if the connection is still being set up or keeps failing.
        val bondedJob = launch {
            while (!result.isCompleted) {
                delay(2_000)
                // Skip the poll while Bluetooth is off: BlueZ removes the device object when the
                // adapter is disabled, so a bond read can only fail and would spam the log every 2 s for
                // the whole pairing window. The window stays open, so polling resumes once BT comes back.
                if (!btOn()) continue
                val newlyBonded = withContext(Dispatchers.IO) { bondedIds(lp.watchesNow(), skip = alreadyBonded) }
                if (newlyBonded.isNotEmpty()) result.complete("ok:Paired")
            }
        }
        // Overall timeout: the gate's end plus the grace.
        val timeoutJob = launch {
            delayUntilWallClock(deadlineMs, wakeups())
            result.complete(pairingGate.scanFailures.timedOut(System.currentTimeMillis()))
        }
        val newState = result.await()
        connectedJob.cancel()
        bondedJob.cancel()
        timeoutJob.cancel()
        synchronized(pairingGate) {
            if (!pairingResult.compareAndSet(result, null)) return@launch
            requireConfirm.set(false)
            pairingConfirmation.decide(false)  // unblock any still-parked agent (no-op if none)
            pairingState.set(newState)
            pairingGate.close()
        }
        log.info { "Pairing result: $newState" }
        // A new watch that was found but never connected may have taken the goal (declined, timed out): give
        // it back to the watch that had it, or nobody reconnects that one (single-watch mode).
        PairingWindow.restoreGoalTo(newState, goalHolderAtOpen)?.let { id ->
            val holder = lp.watchesNow().firstOrNull { it.identifier.asString == id }
            if (holder != null && holder !is ConnectedPebbleDevice) {
                log.info { "Pairing ended without a new watch — handing the connection back to ${holder.displayName()}" }
                holder.connect()
            }
        }
    }

    private fun connectedIds(devices: List<PebbleDevice>): List<String> =
        devices.filterIsInstance<ConnectedPebbleDevice>().map { it.identifier.asString }

    override fun PairStatus(): String =
        pairingState.get().ifEmpty { "error:No pairing in progress" }

    override fun ConfirmPairing(accept: Boolean): String =
        if (pairingConfirmation.decide(accept)) "ok:${if (accept) "accepted" else "declined"}"
        else "error:No pairing confirmation pending"

    override fun Unpair(watch: String): String {
        val lp = libPebbleRef.get() ?: return "error:Daemon not ready"
        val known = lp.watchesNow().filterIsInstance<KnownPebbleDevice>()

        // Targeted: `unpair <name>` forgets just the matching watch (exact-then-unique-substring, like
        // `repair`), leaving any other watches untouched (multi-watch safe).
        if (watch.isNotBlank()) {
            if (known.isEmpty()) return "error:No known watches"
            val match = when (val m = matchOneWatch(known, watch)) {
                is WatchMatch.One -> m.device
                is WatchMatch.Error -> return m.message
            }
            val name = match.displayName()
            unpairOne(match)
            return "ok:Unpaired $name"
        }

        // Blanket: forget() each known watch (stops libpebble3 auto-connect) and clear its BlueZ bond.
        // Only *report* watches that were genuinely still bonded: forget() can leave a wedged
        // KnownPebbleDevice in the list (a stuck standing-connect attempt to a moved/out-of-range watch
        // keeps hasConnectionAttempt true, which blocks WatchManager from evicting it), so the same entry
        // can reappear here on a later 'unpair' even though it's already unpaired.
        val names = known.mapNotNull { d ->
            val name = d.displayName()
            if (unpairOne(d)) name else null
        }
        // Also sweep any leftover bonded Pebble in BlueZ that libpebble3 no longer tracks.
        val swept = clearStalePebbleBonds()
        return when {
            names.isNotEmpty() -> "ok:Unpaired ${names.joinToString(", ")}"
            swept.isNotEmpty() -> "ok:Cleared ${swept.size} stale bond(s)"
            else -> "ok:No paired watch"
        }
    }

    /** Forget one watch's libpebble3 state and clear its BlueZ bond (BLE by object path, Classic by MAC
     *  — works even while connected). Returns whether it was genuinely bonded (for blanket-unpair noise
     *  filtering; a wedged BLE entry reports false). */
    private fun unpairOne(d: KnownPebbleDevice): Boolean {
        val wasBonded = when (val id = d.identifier) {
            is PebbleBleIdentifier -> {
                val bonded = isBonded(id)
                bluezObjectPath(id.asString)?.let(::removeBluezBond)
                d.forget()
                bonded
            }
            is PebbleBtClassicIdentifier -> {
                val path = classicDevicePath(id.macAddress)
                path?.let(::removeBluezBond)
                d.forget()
                path != null
            }
            else -> { d.forget(); false }
        }
        // A deliberate unpair: log it plainly (removeBluezBond's own line reads "stale", which fits the
        // repair/host-bond-lost paths but not a user-driven unpair). Only for genuinely-bonded watches so a
        // blanket `unpair` over wedged/non-bonded entries stays quiet.
        if (wasBonded) log.info { "Unpaired ${d.displayName()} — forgot it and cleared its BlueZ bond" }
        return wasBonded
    }

    private sealed interface WatchMatch {
        data class One(val device: KnownPebbleDevice) : WatchMatch
        data class Error(val message: String) : WatchMatch
    }

    /** Resolve [watch] against [known] (the shared repair/unpair/connect semantics): an exact
     *  case-insensitive displayName match wins, else a unique substring match; zero or several
     *  matches are an `error:` string. The empty-`known` guard is left to each caller (its wording
     *  differs). */
    private fun matchOneWatch(known: List<KnownPebbleDevice>, watch: String): WatchMatch {
        val matches = known.filter { it.displayName().equals(watch, ignoreCase = true) }
            .ifEmpty { known.filter { it.displayName().contains(watch, ignoreCase = true) } }
        return when {
            matches.size == 1 -> WatchMatch.One(matches[0])
            matches.isEmpty() -> WatchMatch.Error("error:No known watch matching '$watch'. Known: " +
                known.joinToString(", ") { it.displayName() })
            else -> WatchMatch.Error("error:'$watch' matches multiple watches (${matches.joinToString(", ") { it.displayName() }}) — be more specific")
        }
    }

    override fun Repair(watch: String): String {
        // An empty name would substring-match every watch, and forget a lone one unasked.
        if (watch.isBlank()) return "error:Name the watch to re-pair"
        val lp = libPebbleRef.get() ?: return "error:Daemon not ready"
        val known = lp.watchesNow().filterIsInstance<KnownPebbleDevice>()
        if (known.isEmpty()) return "error:No known watches — use 'stoandl watch pair' to add one"
        // Substring match (case-insensitive) so 'repair B349' matches "Pebble B349" — no need to type
        // (and shell-escape) the full name. Prefer an exact match if one exists; else require a unique
        // substring hit so we never re-pair the wrong watch.
        val match = when (val m = matchOneWatch(known, watch)) {
            is WatchMatch.One -> m.device
            is WatchMatch.Error -> return m.message
        }
        // Forget ONLY this watch — its libpebble3 state, standing (Trusted) connect intent and BlueZ
        // bond — leaving any other watches untouched (multi-watch safe). Then open the pairing window
        // so the watch (put in pairing mode) re-pairs fresh.
        (match.identifier as? PebbleBleIdentifier)?.let { id ->
            bluezObjectPath(id.asString)?.let(::removeBluezBond)
            bondCache.remove(id.asString)
        }
        match.forget()
        log.info { "Re-pairing ${match.displayName()}: forgot the stale bond, opening pairing window (${PAIRING_WINDOW_MS / 1000}s)" }
        openPairingWindowAndMonitor(lp, repairing = match.identifier.asString)
        return "ok:Re-pairing ${match.displayName()} — put the watch in pairing mode"
    }

    override fun Connect(watch: String): String {
        val lp = libPebbleRef.get() ?: return "error:Daemon not ready"
        val known = lp.watchesNow().filterIsInstance<KnownPebbleDevice>()
        if (known.isEmpty()) return "error:No known watches — use 'stoandl watch pair' to add one"
        if (watch.isBlank()) {
            val resumed = manualDisconnect.resume()
            // Nobody holds the goal (a failed pairing cleared it, or its watch was unpaired): give it back. A
            // holder is any connecting or connected watch, a new one still pairing (not yet known) included.
            val candidates = known.map { GoalCandidate(it.identifier.asString, it.lastConnected.toEpochMilliseconds()) }
            val goalHeld = lp.watchesNow().any { it is ActiveDevice }
            val target = resumeGoalTo(candidates, goalHeld, btOn(), pairingGate.isOpen())
                ?.let { id -> known.first { it.identifier.asString == id } }
            target?.let {
                it.connect()
                log.info { "Connect: no watch held the connection slot, handing it to ${it.displayName()}" }
            }
            return when {
                quietTimeHeld() && resumed -> "ok:Resumed — the connection stays paused until Quiet Time ends"
                quietTimeHeld() -> "ok:The connection is paused for Quiet Time — it comes back when Quiet Time ends"
                resumed -> "ok:Watch connection resumed"
                target != null -> "ok:Connecting ${target.displayName()}"
                else -> "ok:Watch connection wasn't paused"
            }
        }
        // Same exact-then-unique-substring match as repair/unpair.
        val match = when (val m = matchOneWatch(known, watch)) {
            is WatchMatch.One -> m.device
            is WatchMatch.Error -> return m.message
        }
        // A switch waits for an update (the flashing watch needs the link) and for a pairing window (its
        // hand-back at the end would undo the switch).
        if (match !is ActiveDevice) switchRefusal(watchUpdateRunning(), pairingGate.isOpen())?.let { return "error:$it" }
        manualDisconnect.resume()
        if (match is ConnectedPebbleDevice) return "ok:${match.displayName()} already connected"
        // The switch: in single-watch mode requestConnection sets connectGoal on the chosen watch and clears
        // it on every other one, and libpebble3 persists both, so only this watch reconnects after a resume
        // or a restart. Clearing the old watch's goal ends its link or its standing connect attempt (for BLE
        // a Device1.Disconnect, which also cancels BlueZ's own), freeing the one connection slot for this
        // one. No requestDisconnection() for the old watch: the cleared goal is exactly what it would write.
        match.connect()
        log.info { "Connect: handing the connection slot to ${match.displayName()}" }
        return if (quietTimeHeld()) "ok:${match.displayName()} connects when Quiet Time ends"
        else "ok:Connecting ${match.displayName()}"
    }

    override fun Disconnect(): String {
        val lp = libPebbleRef.get() ?: return "error:Daemon not ready"
        val active = lp.watchesNow().filterIsInstance<ConnectedPebbleDevice>().firstOrNull()
        if (watchUpdateRunning()) return "error:A firmware or language update is running — disconnect when it's done"
        if (pairingGate.isOpen()) return "error:A pairing window is open — disconnect when it's closed"
        if (!manualDisconnect.disconnect()) return "ok:Watch connection already paused"
        return "ok:" + (active?.let { "Disconnected ${it.displayName()}" } ?: "Watch connection paused") +
            " — 'stoandl watch connect' resumes it"
    }

    override fun LinkPause(): String = "ok:" + listOfNotNull(
        "manual".takeIf { manualDisconnect.held },
        "quiet_time".takeIf { quietTimeHeld() },
    ).joinToString(",")

    override fun ListWatches(): List<String> {
        val lp = libPebbleRef.get() ?: return emptyList()
        return lp.watchesNow().filterIsInstance<KnownPebbleDevice>().map(::watchRecord)
    }

    override fun WatchDetails(): String {
        val lp = libPebbleRef.get() ?: return "notready:libPebble not ready"
        val dev = lp.watchesNow().filterIsInstance<ConnectedPebbleDevice>().firstOrNull()
            ?: return "notready:No watch connected"
        val info = dev.watchInfo
        // "code" has no libpebble3 source — use the BLE advert-name suffix ("Pebble … B349" → "B349"),
        // the per-watch token the daemon already keys on; empty when the name has no suffix.
        val code = dev.name.substringAfterLast(' ', "")
        val transport = if (dev.usingBtClassic) "Bluetooth Classic" else "Bluetooth LE"
        return "ok:" + listOf(
            dev.displayName(),
            code,
            info.color.uiDescription,
            info.platform.watchType.name,
            transport,
            info.runningFwVersion.stringVersion,
            info.serial,
            dev.batteryLevel?.toString() ?: "",
            relAge(dev.lastConnected.epochSeconds),
        ).joinToString("\t")
    }

    override fun SetWatchNickname(query: String, nickname: String): String {
        val lp = libPebbleRef.get() ?: return "notready:libPebble not ready"
        val known = lp.watchesNow().filterIsInstance<KnownPebbleDevice>()
        if (known.isEmpty()) return "notfound:No known watches — use 'stoandl watch pair' to add one"
        val match = when (val m = matchOneWatch(known, query)) {
            is WatchMatch.One -> m.device
            is WatchMatch.Error -> return m.message.replaceFirst("error:", "notfound:")
        }
        val nick = nickname.trim()
        if (nick.isEmpty()) return "error:Nickname must not be empty"
        return try {
            log.info { "Renaming ${match.displayName()} → $nick" }
            match.setNickname(nick)
            "ok:Renamed to $nick"
        } catch (e: Exception) {
            log.warn(e) { "SetWatchNickname failed" }
            "error:${e.message ?: "rename failed"}"
        }
    }

    // The six sync services' live runtime state (enabled/available/lastSync/key), assembled by
    // PebbleIntegration from its service refs + the live config store — see SyncControl.
    override fun GetSyncStatus(): List<String> = syncControl.status()

    // An alias that writes the service's master key (SYNC_SERVICE_KEYS) like SetConfig.
    override fun SetSyncEnabled(service: String, enabled: Boolean): String =
        syncControl.setEnabled(service, enabled)

    override fun Restart(): String = syncControl.restart()

    // Read off the live config store (reloaded on every write) so a just-set value sticks.
    override fun GetConfig(): List<String> = syncControl.getConfig()

    // `key type label options desc group apply min max unit placeholder page help requires default egress`
    // — the first five columns are the original contract, everything after is appended, so an older client
    // that reads columns positionally is unaffected. ConfigField owns the row so the schema can't drift
    // from the write path.
    override fun GetConfigSchema(): List<String> = GUI_CONFIG_FIELDS.map { it.schemaRow() }

    // Persist + live-apply (validate, write, reload, reconcile the affected subsystem).
    override fun SetConfig(key: String, value: String): String = syncControl.setConfig(key, value)

    // --- Notification filters (global allow/block list, enforced in WatchNotifier.push) -------------
    override fun NotifListFilters(): List<String> =
        notificationFilters.list().map { "${it.pattern}\t${it.action.name.lowercase()}" }

    override fun NotifAddFilter(pattern: String, action: String): String =
        notificationFilters.add(pattern, action)

    override fun NotifRemoveFilter(pattern: String): String =
        notificationFilters.remove(pattern)

    override fun ListChatFavourites(): List<String> = chatControl.list()

    override fun AddChatFavourite(name: String, number: String): String = chatControl.add(name, number)

    override fun RemoveChatFavourite(id: String): String = chatControl.remove(id)

    override fun MoveChatFavourite(id: String, position: Int): String = chatControl.move(id, position)

    override fun ChatStatus(): String = chatControl.status()

    override fun SendChat(number: String, text: String): String = chatControl.send(number, text)
}

/** Map a GUI config key to the sync subsystem `reconcile` must re-apply for it to take effect live, or
 *  null when the value is read live by its consumer with nothing to restart (notification.per_app →
 *  the push gate; geolocation.enabled → LiveGeolocation; firmware.notify, firmware.auto_update(_window) → the
 *  notifier loop; tts.* →
 *  each synthesis; calendar.todos → the to-do writer; call.* → each call; plugins.complications → the
 *  Preferences plugin; store.check_updates → StoreUpdateChecker). `store` (store.enabled, store.sources)
 *  re-projects the pbw download gate and clears the store's caches when a store went. `libpebble` only re-projects the
 *  config libpebble3 reads live: the catch-up window, notification.respect_dnd, notification.window_state
 *  (offered to the watch at its next connect), plugins.preferred (whose weather/location choice also refreshes
 *  the weather), chat.replies (ChatManager's replies record), and the calendar knobs, on which PhoneCalendarSyncer
 *  re-syncs by itself (a `calendar` refresh on top would be a second sync). */
internal fun serviceForConfigKey(key: String): String? = when {
    key.startsWith("weather.") -> "weather"
    key.startsWith("music.") -> "music"
    key.startsWith("health.") -> "health"
    key.startsWith("battery.") -> "battery"
    key == "dnd.sync" -> "dnd"
    key == "appearance.follow_desktop" -> "appearance"
    key.startsWith("alarms.") -> "alarms"
    key == "calendar.todos" -> null
    key in LIBPEBBLE_CALENDAR_KEYS -> "libpebble"
    key.startsWith("calendar.") -> "calendar"
    key == "plugins.complications" -> null
    key == "plugins.preferred" -> "libpebble"
    key.startsWith("plugins.") -> "plugins"
    key.startsWith("apps.") -> "apps"
    key == "store.enabled" || key == "store.sources" -> "store"
    key == "notification.forward" -> "notifications"
    key == "notification.images" -> "images"
    key == "notification.catch_up_minutes" -> "libpebble"
    key == "notification.respect_dnd" -> "libpebble"
    key == "notification.window_state" -> "libpebble"
    key == "chat.replies" -> "libpebble"
    else -> null
}

/** The calendar keys [libPebbleConfigOf] projects into the WatchConfig PhoneCalendarSyncer follows. */
private val LIBPEBBLE_CALENDAR_KEYS = setOf("calendar.reminders", "calendar.show_declined", "calendar.pin_colors", "calendar.reminder_vibe")
