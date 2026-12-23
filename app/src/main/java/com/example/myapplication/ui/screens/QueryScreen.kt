package com.example.myapplication.ui.screens

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.myapplication.QueryResultActivity
import com.example.myapplication.R
import com.example.myapplication.SessionManager

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueryScreen(
    onSearchClick: (String, String, String) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    var playerName by remember { mutableStateOf("") }
    var selectedGame by remember { mutableStateOf("bf1") }
    var selectedPlatform by remember { mutableStateOf("pc") }

    val scrollState = rememberScrollState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // 搜索输入框
        OutlinedTextField(
            value = playerName,
            onValueChange = { playerName = it },
            label = { Text(stringResource(R.string.hint_player_name)) },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null
                )
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(16.dp))

        // 搜索按钮
        Button(
            onClick = {
                if (!SessionManager.isLoggedIn(context)) {
                    Toast.makeText(context, context.getString(R.string.msg_login_required), Toast.LENGTH_SHORT).show()
                    return@Button
                }
                if (playerName.trim().isEmpty()) {
                    Toast.makeText(context, context.getString(R.string.msg_input_empty), Toast.LENGTH_SHORT).show()
                    return@Button
                }

                val intent = Intent(context, QueryResultActivity::class.java).apply {
                    putExtra(QueryResultActivity.EXTRA_PLAYER_NAME, playerName.trim())
                    putExtra(QueryResultActivity.EXTRA_GAME, selectedGame)
                    putExtra(QueryResultActivity.EXTRA_PLATFORM, selectedPlatform)
                }
                context.startActivity(intent)
            },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = stringResource(R.string.btn_search))
        }

        Spacer(modifier = Modifier.height(20.dp))

        // 紧凑分段选择器区域 (版本与平台)
        ElevatedCard(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.elevatedCardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                // 版本选择 (SegmentedButton, 不带勾选图标)
                Text(
                    text = stringResource(R.string.label_version),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(8.dp))
                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val games = listOf(
                        "bf1" to stringResource(R.string.game_bf1),
                        "bf4" to stringResource(R.string.game_bf4),
                        "bfv" to stringResource(R.string.game_bfv)
                    )
                    games.forEachIndexed { index, (key, label) ->
                        SegmentedButton(
                            selected = selectedGame == key,
                            onClick = { selectedGame = key },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = games.size),
                            icon = {}
                        ) {
                            Text(text = label, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant
                )

                // 平台选择 (SegmentedButton, PC 使用电脑图标，PlayStation / Xbox 使用手柄图标)
                Text(
                    text = stringResource(R.string.label_platform),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(8.dp))
                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val platforms = listOf(
                        "pc" to stringResource(R.string.platform_pc),
                        "ps4" to stringResource(R.string.platform_ps),
                        "xboxone" to stringResource(R.string.platform_xbox)
                    )
                    platforms.forEachIndexed { index, (key, label) ->
                        SegmentedButton(
                            selected = selectedPlatform == key,
                            onClick = { selectedPlatform = key },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = platforms.size),
                            icon = {
                                val iconVector = if (key == "pc") Icons.Rounded.Computer else Icons.Rounded.SportsEsports
                                Icon(
                                    imageVector = iconVector,
                                    contentDescription = null,
                                    modifier = Modifier.size(SegmentedButtonDefaults.IconSize)
                                )
                            }
                        ) {
                            Text(text = label, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}
