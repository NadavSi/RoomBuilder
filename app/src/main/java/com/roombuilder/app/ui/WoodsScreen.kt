@file:OptIn(ExperimentalMaterial3Api::class)

package com.roombuilder.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.roombuilder.app.model.MaterialSettings
import com.roombuilder.app.model.Stock
import com.roombuilder.app.model.Wood
import com.roombuilder.app.model.WoodUse
import com.roombuilder.app.model.mm

private val SHEET_NAMES = listOf(
    "Plywood", "Birch plywood", "Oak-veneered MDF", "Walnut-veneered plywood", "Ash-veneered plywood",
    "MDF", "Moisture-resistant MDF", "White melamine chipboard", "Pine furniture board", "Oak furniture board",
    "Solid oak worktop", "Beech worktop", "OSB", "Hardboard",
)
private val TIMBER_NAMES = listOf("Pine timber", "Spruce timber", "Oak timber", "Beech timber", "Sawn treated timber")

/**
 * Your woods and boards: everything the builds can be made of. Each job (main boards, backs, doors,
 * worktops, timber) takes one of them in the templates; Claude chooses from the whole list.
 */
@Composable
fun WoodsScreen(vm: AppViewModel, onMenu: () -> Unit) {
    val m = vm.materials
    var editing by remember { mutableStateOf<Wood?>(null) }
    var adding by remember { mutableStateOf(false) }

    Scaffold(
        topBar = { TopBar("Woods", onMenu = onMenu) },
        containerColor = Paper,
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { adding = true }, containerColor = Forest, contentColor = Color.White,
                icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Add a wood") })
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Panel {
                    SectionTitle("Used for")
                    Hint("The plans use these unless you ask for something else. Claude also mixes in others from your list where they suit the piece.")
                    Spacer(Modifier.height(6.dp))
                    WoodUse.entries.forEach { u -> UseRow(u, m) { w -> vm.saveMaterials(m.copy(uses = m.uses + (u to w.id))) } }
                }
            }
            item { SectionTitle("Your woods", "${m.woods.size}") }
            itemsIndexed(m.woods, key = { _, w -> w.id }) { _, w ->
                val uses = WoodUse.entries.filter { m.wood(it).id == w.id }
                Panel(Modifier.clickable { editing = w }, padding = 0.dp) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Swatch(w.color, 36)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(w.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text((if (w.stock == Stock.TIMBER) "Timber · " else "Sheet · ") + w.sizeText,
                                style = MaterialTheme.typography.bodySmall, color = Muted)
                            if (uses.isNotEmpty()) Text(uses.joinToString(" · ") { it.label }, style = MaterialTheme.typography.labelSmall, color = Forest)
                        }
                    }
                }
            }
            item {
                Hint("Change a single part's wood under Build → Materials. Changing a wood here re-works the cut layouts; " +
                    "remake the plan for the parts to take a new thickness.")
            }
        }
    }

    if (adding) WoodDialog(null, m, onDismiss = { adding = false }) { w -> vm.saveMaterials(m.copy(woods = m.woods + w)); adding = false }
    editing?.let { old ->
        WoodDialog(old, m, onDismiss = { editing = null },
            onDelete = { vm.saveMaterials(without(m, old)); editing = null }) { w ->
            vm.saveMaterials(m.copy(woods = m.woods.map { if (it.id == old.id) w else it })); editing = null
        }
    }
}

/** The list without [w]; any job it had goes to the first other wood of its kind. */
private fun without(m: MaterialSettings, w: Wood): MaterialSettings {
    val rest = m.woods.filter { it.id != w.id }
    val uses = m.uses.mapValues { (u, id) -> if (id == w.id) rest.firstOrNull { it.stock == u.stock }?.id ?: id else id }
    return m.copy(woods = rest, uses = uses)
}

@Composable
private fun UseRow(u: WoodUse, m: MaterialSettings, onPick: (Wood) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val w = m.wood(u)
    Box {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { open = true }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(u.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(u.detail, style = MaterialTheme.typography.labelSmall, color = Muted)
            }
            Swatch(w.color, 18)
            Text(w.label, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 8.dp).widthIn(max = 150.dp))
            Icon(Icons.Filled.ArrowDropDown, "Choose", tint = Muted)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            m.woods.filter { it.stock == u.stock }.forEach { o ->
                DropdownMenuItem(
                    leadingIcon = { Swatch(o.color, 18) },
                    text = { Text(o.label + if (o.id == w.id) "  ✓" else "") },
                    onClick = { open = false; onPick(o) },
                )
            }
        }
    }
}

@Composable
internal fun Swatch(color: Int, sizeDp: Int, selected: Boolean = false, onClick: (() -> Unit)? = null) {
    Box(
        Modifier.size(sizeDp.dp).clip(CircleShape).background(Color(color))
            .border(if (selected) BorderStroke(3.dp, Forest) else BorderStroke(1.dp, Color.Black.copy(alpha = 0.15f)), CircleShape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    )
}

/** Add or change a wood: its name, sheet or timber, sizes and colour. */
@Composable
private fun WoodDialog(
    old: Wood?, m: MaterialSettings, onDismiss: () -> Unit, onDelete: (() -> Unit)? = null, onSave: (Wood) -> Unit,
) {
    var stock by remember { mutableStateOf(old?.stock ?: Stock.SHEET) }
    var name by remember { mutableStateOf(old?.name ?: "") }
    var thick by remember { mutableStateOf(old?.thicknessMm?.mm() ?: "18") }
    var length by remember { mutableStateOf(old?.lengthMm?.mm() ?: "2440") }
    var width by remember { mutableStateOf(old?.widthMm?.mm() ?: "1220") }
    var color by remember { mutableIntStateOf(old?.color ?: Wood.BIRCH) }
    fun num(s: String) = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 }
    val ok = name.isNotBlank() && num(thick) != null && num(length) != null && num(width) != null
    val timber = stock == Stock.TIMBER
    // the last sheet or timber can't go: the templates need one of each
    val canDelete = old != null && m.woods.count { it.stock == old.stock } > 1
    val numKeys = KeyboardOptions(keyboardType = KeyboardType.Decimal)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (old == null) "Add a wood" else "Change wood") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf(Stock.SHEET to "Sheet", Stock.TIMBER to "Timber").forEachIndexed { i, (s, l) ->
                        SegmentedButton(selected = stock == s, shape = SegmentedButtonDefaults.itemShape(i, 2), onClick = {
                            if (stock != s) {
                                stock = s
                                // sensible starting sizes for the other kind
                                if (s == Stock.TIMBER) { thick = "45"; width = "70"; length = "2400" } else { thick = "18"; width = "1220"; length = "2440" }
                            }
                        }) { Text(l) }
                    }
                }
                ComboField(name, { name = it }, "Name", if (timber) TIMBER_NAMES else SHEET_NAMES)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(thick, { thick = it }, label = { Text(if (timber) "Thick" else "Thickness") }, singleLine = true,
                        keyboardOptions = numKeys, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f), suffix = { Text("mm") })
                    if (timber) OutlinedTextField(width, { width = it }, label = { Text("Wide") }, singleLine = true,
                        keyboardOptions = numKeys, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f), suffix = { Text("mm") })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(length, { length = it }, label = { Text(if (timber) "Stock length" else "Sheet length") }, singleLine = true,
                        keyboardOptions = numKeys, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f))
                    if (!timber) OutlinedTextField(width, { width = it }, label = { Text("Sheet width") }, singleLine = true,
                        keyboardOptions = numKeys, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f))
                }
                Text("Colour in the 3D views", style = MaterialTheme.typography.labelMedium, color = Muted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Wood.COLORS.forEach { c -> Swatch(c, 24, selected = c == color) { color = c } }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = ok, onClick = {
                onSave(Wood(
                    id = old?.id ?: java.util.UUID.randomUUID().toString(), name = name.trim(), stock = stock,
                    thicknessMm = num(thick)!!, lengthMm = num(length)!!, widthMm = num(width)!!, color = color,
                ))
            }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (onDelete != null && canDelete) TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
