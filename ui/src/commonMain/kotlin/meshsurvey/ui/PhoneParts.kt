package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Phone redesign (Astra pack 14): the small parts the phone screens share. A section is a condensed heading with an optional
 * link at its right ("Manage ›"); a list card holds rows, each a full-width touch target with a title, one muted line and a
 * chevron. They read the same in every theme: Field themes get the instrument panel, the classic themes a plain framed card.
 */

/** A section heading: the name in condensed capitals and an optional link at the right edge. */
@Composable
internal fun PhoneSection(title: String, link: String? = null, onLink: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title.uppercase(), style = Condensed, fontSize = 18.sp, letterSpacing = 1.sp, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (link != null && onLink != null) TextButton(onClick = onLink, modifier = Modifier.heightIn(min = Dimens.touch)) {
            Text("${link.uppercase()}  ›", style = Condensed, fontSize = 15.sp, letterSpacing = 0.8.sp)
        }
    }
}

/** A framed card that holds [PhoneRow]s, with a hairline between them. */
@Composable
internal fun PhoneListCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val shell = if (Field.on) Modifier.fieldPanel(ticks = false)
        else Modifier.clip(RoundedCornerShape(6.dp)).background(Pal.overlay.copy(alpha = 0.5f)).border(1.dp, Pal.divider, RoundedCornerShape(6.dp))
    Column(modifier.fillMaxWidth().then(shell)) { content() }
}

/** The hairline between two rows of a [PhoneListCard]. */
@Composable
internal fun PhoneRowDivider() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(1.dp).background(Pal.divider))
}

/**
 * One row of a phone list: an optional [lead] (an icon or a small picture), the [title], one muted [sub] line, and a chevron
 * when it opens something. The whole row is the touch target (at least 56 dp tall).
 */
@Composable
internal fun PhoneRow(title: String, sub: String? = null, onClick: (() -> Unit)? = null, clickLabel: String? = null,
                      lead: (@Composable () -> Unit)? = null, trail: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
        .then(if (onClick != null) Modifier.clickable(onClickLabel = clickLabel ?: "Open $title", onClick = onClick) else Modifier)
        .padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (lead != null) Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) { lead() }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!sub.isNullOrBlank()) Text(sub, fontSize = 13.sp, color = Pal.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (trail != null) trail()
        if (onClick != null) Text("›", fontSize = 24.sp, color = Pal.muted)
    }
}

/** A plain glyph used as a row's lead where there is no Field icon for it. */
@Composable
internal fun PhoneGlyph(glyph: String) {
    Text(glyph, fontSize = 20.sp, color = StageInk.rx)
}

/**
 * Phone, Field Edition: Comms holds Messages and Live packets (Astra pack 14, frame 6). Two halves, the current one lit;
 * a tap on the other opens it. Live packets is still in Tools and the Home favourites too.
 */
@Composable
internal fun CommsSwitch(model: UiModel, current: Tab) {
    if (Ax.on) {
        val tabs = listOf(Tab.CHAT, Tab.MONITOR)
        AxSegmented(listOf("Messages", "Live packets"), tabs.indexOf(current), Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { i ->
            if (tabs[i] != current) model.tabRequest = tabs[i]
        }
        return
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).border(1.dp, Pal.divider, RoundedCornerShape(6.dp)).padding(3.dp)) {
        listOf(Tab.CHAT to "Messages", Tab.MONITOR to "Live packets").forEach { (t, label) ->
            val on = t == current
            Box(Modifier.weight(1f).heightIn(min = Dimens.touch).clip(RoundedCornerShape(4.dp))
                .background(if (on) StageInk.rx.copy(alpha = 0.22f) else Color.Transparent)
                .clickable(onClickLabel = "Open $label") { if (!on) model.tabRequest = t }
                .semantics { selected = on }, contentAlignment = Alignment.Center) {
                Text(label.uppercase(), style = Condensed, fontSize = 16.sp, letterSpacing = 1.sp,
                    color = if (on) StageInk.rx else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}
