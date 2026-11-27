package dev.cm4ker.meshnet.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors

@Composable
fun NodesScreen(
    snapshot: SessionSnapshot,
    onOpenContact: (ContactRecord) -> Unit
) {
    val c = LocalOmmeshColors.current

    if (snapshot.contacts.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(c.bg),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Узлы ещё не обнаружены",
                color = c.textMuted,
                fontSize = 15.sp
            )
        }
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
    ) {
        items(snapshot.contacts, key = { it.publicKey }) { node ->
            val badgeColor = when (node.type) {
                2 -> c.warning
                3 -> c.success
                4 -> c.accent
                else -> c.accent
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenContact(node) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(badgeColor.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = node.name.ifBlank { node.publicKey }.take(1).uppercase(),
                        color = badgeColor,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = node.name.ifBlank { node.publicKey.take(10) },
                            color = c.text,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Surface(
                            color = badgeColor.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = node.typeLabel,
                                color = badgeColor,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = node.publicKey.take(16).uppercase(),
                        color = c.textFaint,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
            HorizontalDivider(
                color = c.border,
                thickness = 0.5.dp,
                modifier = Modifier.padding(start = 68.dp)
            )
        }
    }
}
