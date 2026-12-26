package com.example.myapplication.ui.screens

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.example.myapplication.BfApiClient
import com.example.myapplication.R
import com.example.myapplication.SessionManager

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen() {
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }

    // 启动应用时，若当前已登录，随机对已拥有的一个游戏版本做最简查询验证 Cookie，失效时按 NoneBot 逻辑自动刷新
    LaunchedEffect(Unit) {
        if (SessionManager.isLoggedIn(context) && SessionManager.shouldValidateOnStartup()) {
            SessionManager.markStartupValidated()
            if (SessionManager.getCachedAccountData(context) != null) {
                BfApiClient.validateAndRefreshSessionOnStartup(context)
            }
        }
    }

    val titles = listOf(
        stringResource(R.string.title_login),
        stringResource(R.string.title_query),
        stringResource(R.string.title_about)
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = titles[selectedTab],
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surfaceContainer
            ) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = {
                        Icon(
                            imageVector = if (selectedTab == 0) Icons.Rounded.Person else Icons.Outlined.Person,
                            contentDescription = stringResource(R.string.title_login)
                        )
                    },
                    label = { Text(stringResource(R.string.title_login)) }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = {
                        Icon(
                            imageVector = if (selectedTab == 1) Icons.Rounded.Search else Icons.Outlined.Search,
                            contentDescription = stringResource(R.string.title_query)
                        )
                    },
                    label = { Text(stringResource(R.string.title_query)) }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = {
                        Icon(
                            imageVector = if (selectedTab == 2) Icons.Rounded.Info else Icons.Outlined.Info,
                            contentDescription = stringResource(R.string.title_about)
                        )
                    },
                    label = { Text(stringResource(R.string.title_about)) }
                )
            }
        }
    ) { innerPadding ->
        val modifier = Modifier.padding(innerPadding)
        when (selectedTab) {
            0 -> LoginScreen(modifier = modifier)
            1 -> QueryScreen(modifier = modifier)
            2 -> AboutScreen(modifier = modifier)
        }
    }
}
