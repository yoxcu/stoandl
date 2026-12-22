package de.yoxcu.stoandl.notification

import de.yoxcu.stoandl.pebble.WatchPrefsControl
import io.rebble.libpebblecommon.connection.ActiveDevice
import io.rebble.libpebblecommon.connection.ConnectedPebbleDevice
import io.rebble.libpebblecommon.connection.KnownPebbleDevice
import io.rebble.libpebblecommon.connection.PebbleDevice
import io.rebble.libpebblecommon.database.entity.AttributesListBuilder
import io.rebble.libpebblecommon.database.entity.WatchPrefMinFirmware
import io.rebble.libpebblecommon.metadata.WatchType
import io.rebble.libpebblecommon.packets.blobdb.TimelineIcon
import io.rebble.libpebblecommon.services.FirmwareVersion

/**
 * Where a notification's app name goes on the watch: `notification.app_name`, or an app's own override
 * ([AppNamePlacements]). PebbleOS draws a notification card in a fixed order, an AppName header line (small),
 * Title (bold), Subtitle (the largest bold font), LocationName (small, regular), Body, and the host can't change
 * fonts or order, so the only choice is which text goes into which attribute. From 4.48 a Pebble Time 2 draws a
 * banner title instead of the header line ([hasBannerTitle]): the app name for most apps, the person or chat for
 * a messaging or email one ([MESSAGING_ICONS], [EMAIL_ICONS]) or one that names a Sender.
 */
enum class AppNamePlacement(val token: String) {
    /** The LocationName attribute: a small line under the title. */
    SMALL("small"),
    /** The Subtitle attribute, when the source has no subtitle of its own: large and bold. */
    SUBTITLE("subtitle"),
    /** The AppName attribute (30): a small header line above the title, or on a Time 2 from 4.48 the banner of
     *  an app that isn't a messaging or email one and names no Sender (those show no app name at all). The
     *  watch's notification history also titles a default-icon app's row with it, on every firmware. */
    HEADER("header"),
    /** Not on the card; the icon and colour still tell the app. */
    OFF("off");

    companion object {
        /** The placement for a `stoandl.conf` or store token (case-insensitive), or null if unknown. */
        fun parse(token: String): AppNamePlacement? =
            entries.firstOrNull { it.token.equals(token.trim(), ignoreCase = true) }

        /** Every token, `small|subtitle|header|off`, for usage and error texts. */
        val TOKENS: String = entries.joinToString("|") { it.token }
    }
}

/** The text a watch notification carries; null = the attribute isn't sent. [small] is LocationName, [header]
 *  AppName. */
data class WatchFields(
    val title: String,
    val subtitle: String?,
    val small: String?,
    val body: String?,
    val header: String? = null,
)

/** The firmware that draws the Time 2's banner title (PebbleOS `365492c3b`, v4.48.0). */
private val BANNER_TITLE_FROM = WatchPrefMinFirmware(4, 48)

/** Whether a watch draws a notification's banner title and routes it by the rules [watchFields] follows with
 *  `bannerTitle`: PebbleOS 4.48 on a large rectangular display (`NOTIFICATION_LAYOUT_BANNER_TITLE`, emery). */
internal fun hasBannerTitle(watchType: WatchType, firmware: FirmwareVersion): Boolean =
    watchType == WatchType.EMERY && BANNER_TITLE_FROM.isMetBy(firmware)

/**
 * [hasBannerTitle] for the watch a notification sent now goes to: the connected one, else a known one
 * connecting (it holds the connect goal), else the most recently connected one, which holds the goal while the
 * link is away (a Quiet Time link pause, `watch disconnect`, out of range, a resume) unless `watch connect`
 * moved it. So a notification stored now and delivered by catch-up on reconnect is laid out for that watch,
 * by the firmware and board it last reported. False before the watches are loaded ([watches] null) or with none
 * known.
 */
internal fun bannerTitleFor(watches: List<PebbleDevice>?): Boolean {
    if (watches == null) return false
    watches.filterIsInstance<ConnectedPebbleDevice>().firstOrNull()?.watchInfo?.let { info ->
        return hasBannerTitle(info.platform.watchType, info.runningFwVersion)
    }
    val known = watches.filterIsInstance<KnownPebbleDevice>()
    val target = known.firstOrNull { it is ActiveDevice } ?: known.maxByOrNull { it.lastConnected } ?: return false
    val firmware = WatchPrefsControl.firmwareOf(target.runningFwVersion) ?: return false
    return hasBannerTitle(target.watchType.watchType, firmware)
}

/** The tiny icons PebbleOS takes for a messaging app (`prv_is_messaging_icon`, `notification_layout.c` at v4.48.3).
 *  Its `NOTIFICATION_AIRMAIL` email icon has no [TimelineIcon], so stoandl never sends it. */
internal val MESSAGING_ICONS: Set<TimelineIcon> = setOf(
    TimelineIcon.GenericSms, TimelineIcon.NotificationBeeper, TimelineIcon.NotificationBlackberryMessenger,
    TimelineIcon.NotificationDiscord, TimelineIcon.NotificationElement, TimelineIcon.NotificationFacebookMessenger,
    TimelineIcon.NotificationGoogleChat, TimelineIcon.NotificationGoogleHangouts, TimelineIcon.NotificationGoogleMessenger,
    TimelineIcon.NotificationHipChat, TimelineIcon.NotificationKakaoTalk, TimelineIcon.NotificationKik,
    TimelineIcon.NotificationLine, TimelineIcon.NotificationSignal, TimelineIcon.NotificationSkype,
    TimelineIcon.NotificationSlack, TimelineIcon.NotificationTeams, TimelineIcon.NotificationTelegram,
    TimelineIcon.NotificationViber, TimelineIcon.NotificationWeChat, TimelineIcon.NotificationWhatsapp,
)

/** The tiny icons PebbleOS takes for an email app (`prv_is_email_icon`, same file). */
internal val EMAIL_ICONS: Set<TimelineIcon> = setOf(
    TimelineIcon.GenericEmail, TimelineIcon.NotificationGmail, TimelineIcon.NotificationGoogleInbox,
    TimelineIcon.NotificationMailbox, TimelineIcon.NotificationOutlook, TimelineIcon.NotificationYahooMail,
)

/** Whether the banner-title firmware lays a notification out as a message or an email (the person or chat in
 *  the banner, no app name): it names a [sender] or its [icon] is a messaging or email one. */
internal fun isMessagingOrEmail(icon: TimelineIcon, sender: String?): Boolean =
    !sender.isNullOrBlank() || icon in MESSAGING_ICONS || icon in EMAIL_ICONS

/** The conversation an extension's notification belongs to, for "Mute <chat>": the [sender] it names (a room),
 *  else, for a messaging [icon], the [title] (a direct chat's person). Null for anything else, a mail among it. */
internal fun chatOfMessage(icon: TimelineIcon?, sender: String?, title: String): String? = when {
    icon in EMAIL_ICONS -> null
    !sender.isNullOrBlank() -> sender
    icon in MESSAGING_ICONS -> title
    else -> null
}

/**
 * The text attributes for a notification from [appName]. A source's own [subtitle] (an extension's) keeps
 * the subtitle slot; the app name goes where [placement] says, and is left out when it would repeat the
 * title or that subtitle (an app that titles a notification with its own name, `notify-send -a Demo Demo`),
 * so no line shows twice.
 *
 * With [bannerTitle] (the connected watch draws one, [hasBannerTitle]) two rules keep the firmware's banner
 * right. A subtitle equal to the [sender] is dropped: the firmware puts the Sender in the banner only when no
 * Subtitle comes with it, and would otherwise show the person in the banner and the chat as the card's title (a
 * Matrix group message). And for a [messagingOrEmail] item the `subtitle` placement falls back to the small line,
 * as the firmware would make an app name in the Subtitle the card's title. The callers decide this when they
 * send, for the watch the record goes to ([bannerTitleFor]: the connected one, else the one that reconnects): a
 * record later re-synced to another watch keeps the layout chosen for that one.
 */
fun watchFields(
    appName: String,
    title: String,
    subtitle: String?,
    body: String,
    placement: AppNamePlacement,
    bannerTitle: Boolean = false,
    sender: String? = null,
    messagingOrEmail: Boolean = false,
): WatchFields {
    val given = subtitle?.takeIf { it.isNotBlank() }
    val own = given?.takeUnless { s ->
        bannerTitle && sender != null && s.trim().equals(sender.trim(), ignoreCase = true)
    }
    val name = appName.trim().takeIf { n ->
        n.isNotEmpty() && !n.equals(title.trim(), ignoreCase = true) &&
            (given == null || !n.equals(given.trim(), ignoreCase = true))
    }
    val where = if (bannerTitle && messagingOrEmail && placement == AppNamePlacement.SUBTITLE) AppNamePlacement.SMALL
        else placement
    return WatchFields(
        title = title,
        subtitle = own ?: name?.takeIf { where == AppNamePlacement.SUBTITLE },
        small = name?.takeIf { where == AppNamePlacement.SMALL },
        body = body.takeIf { it.isNotEmpty() },
        header = name?.takeIf { where == AppNamePlacement.HEADER },
    )
}

/** Add [fields] to a notification's attributes: Title always (the firmware requires it), the rest when set. */
fun AttributesListBuilder.watchText(fields: WatchFields) {
    title { fields.title }
    fields.subtitle?.let { s -> subtitle { s } }
    fields.small?.let { s -> location { s } }
    fields.body?.let { b -> body { b } }
    fields.header?.let { h -> appName { h } }
}
