package com.nmoreland.gitsweep

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.File

enum class SortMode(val label: String) { FOUND("Found order"), STARS("Stars"), UPDATED("Updated") }

@Composable
fun GitSweepApp(vm: SearchViewModel) {
    var showSettings by rememberSaveable { mutableStateOf(false) }
    val running = vm.state.running
    val view = LocalView.current
    DisposableEffect(running) {
        // Keep the screen on during a sweep so Android doesn't pause it.
        view.keepScreenOn = running
        onDispose { view.keepScreenOn = false }
    }
    if (showSettings) {
        BackHandler { showSettings = false }
        SettingsScreen(vm.settings) { showSettings = false }
    } else {
        SearchScreen(vm) { showSettings = true }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(vm: SearchViewModel, openSettings: () -> Unit) {
    val s = vm.state
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var prompt by rememberSaveable { mutableStateOf("") }
    var scopes by remember { mutableStateOf(vm.settings.scopes) }
    var useClaude by remember { mutableStateOf(vm.settings.useClaude) }
    var tab by rememberSaveable { mutableStateOf(Scope.REPOS) }
    var filter by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(SortMode.FOUND) }
    var showPlan by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }

    val startSweep = {
        if (prompt.isNotBlank() && scopes.isNotEmpty() && !s.running) {
            focusManager.clearFocus()
            keyboard?.hide()
            vm.start(prompt, scopes, useClaude)
        }
    }

    val shown = remember(s.version, tab, filter, sort) {
        val f = filter.trim().lowercase()
        val matching = vm.items(tab).filter { item ->
            f.isEmpty() || item.title.lowercase().contains(f) ||
                item.description.lowercase().contains(f) ||
                item.repo.orEmpty().lowercase().contains(f) ||
                item.extra.lowercase().contains(f)
        }
        when (sort) {
            SortMode.FOUND -> matching
            SortMode.STARS -> matching.sortedByDescending { it.stars ?: -1 }
            SortMode.UPDATED -> matching.sortedByDescending { it.updated.orEmpty() }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("GitSweep") },
                actions = {
                    if (vm.allCount() > 0) {
                        IconButton(onClick = { shareCsv(context, vm.allItems()) }) {
                            Icon(Icons.Filled.Share, contentDescription = "Export CSV")
                        }
                    }
                    IconButton(onClick = openSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("What should I find on GitHub?") },
                    placeholder = { Text("e.g. every PS4 game mod") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { startSweep() }),
                )
            }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Scope.entries.forEach { sc ->
                        FilterChip(
                            selected = sc in scopes,
                            onClick = {
                                scopes = if (sc in scopes) scopes - sc else scopes + sc
                                vm.settings.scopes = scopes
                            },
                            label = { Text(sc.label) },
                        )
                    }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = useClaude, modifier = Modifier.testTag("claudeSwitch"), onCheckedChange = {
                        useClaude = it
                        vm.settings.useClaude = it
                    })
                    Spacer(Modifier.width(12.dp))
                    Text(
                        if (useClaude) "Claude plans the searches" else "Keyword plan (free)",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            item {
                if (s.running) {
                    OutlinedButton(onClick = { vm.cancel() }, modifier = Modifier.fillMaxWidth()) {
                        Text("Stop")
                    }
                } else {
                    Button(
                        onClick = { startSweep() },
                        enabled = prompt.isNotBlank() && scopes.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Sweep GitHub") }
                }
            }
            if (s.phase.isNotEmpty()) {
                item {
                    StatusCard(
                        s = s,
                        showPlan = showPlan,
                        showLog = showLog,
                        togglePlan = { showPlan = !showPlan },
                        toggleLog = { showLog = !showLog },
                    )
                }
            }
            if (vm.allCount() > 0) {
                item {
                    ScrollableTabRow(selectedTabIndex = Scope.entries.indexOf(tab), edgePadding = 0.dp) {
                        Scope.entries.forEach { sc ->
                            Tab(
                                selected = sc == tab,
                                onClick = { tab = sc },
                                text = { Text("${sc.label} ${s.counts[sc] ?: 0}") },
                            )
                        }
                    }
                }
                item {
                    OutlinedTextField(
                        value = filter,
                        onValueChange = { filter = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Filter these results") },
                        singleLine = true,
                    )
                }
                item {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SortMode.entries.forEach { mode ->
                            FilterChip(selected = sort == mode, onClick = { sort = mode }, label = { Text(mode.label) })
                        }
                    }
                }
                item {
                    Text("Showing ${shown.size}", style = MaterialTheme.typography.labelMedium)
                }
                items(shown, key = { it.key }) { item ->
                    ResultCard(item) { openUrl(context, item.url) }
                }
            }
        }
    }
}

@Composable
fun StatusCard(
    s: UiState,
    showPlan: Boolean,
    showLog: Boolean,
    togglePlan: () -> Unit,
    toggleLog: () -> Unit,
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(s.phase, style = MaterialTheme.typography.titleSmall)
            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (s.running) {
                if (s.queriesTotal > 0) {
                    LinearProgressIndicator(
                        progress = { s.queriesDone.toFloat() / s.queriesTotal },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            if (s.queriesTotal > 0) {
                Text(
                    "Searches ${s.queriesDone}/${s.queriesTotal} · GitHub calls ${s.calls}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            val counts = Scope.entries.filter { (s.counts[it] ?: 0) > 0 }
                .joinToString(" · ") { "${it.label}: ${s.counts[it]}" }
            if (counts.isNotEmpty()) Text(counts, style = MaterialTheme.typography.bodySmall)
            Row {
                TextButton(onClick = togglePlan, enabled = s.plan != null) {
                    Text(if (showPlan) "Hide plan" else "Show plan")
                }
                TextButton(onClick = toggleLog) { Text(if (showLog) "Hide log" else "Show log") }
            }
            if (showPlan) {
                s.plan?.queries?.forEach { (scope, queries) ->
                    Text(scope.label, style = MaterialTheme.typography.labelMedium)
                    queries.forEach {
                        Text("• $it", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    }
                }
            }
            if (showLog) {
                s.log.takeLast(80).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

@Composable
fun ResultCard(item: ResultItem, onClick: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                item.title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val repo = item.repo
            if (!repo.isNullOrBlank() && repo != item.title) {
                Text(repo, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            if (item.description.isNotBlank()) {
                Text(
                    item.description,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val meta = listOfNotNull(
                item.stars?.let { "★ $it" },
                item.updated?.take(10)?.takeIf { it.isNotBlank() }?.let { "updated $it" },
                item.extra.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(
                    meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(settings: Settings, onBack: () -> Unit) {
    var githubToken by remember { mutableStateOf(settings.githubToken) }
    var anthropicKey by remember { mutableStateOf(settings.anthropicKey) }
    var model by remember { mutableStateOf(settings.claudeModel) }
    var max by remember { mutableStateOf(settings.maxPerScope.toString()) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SecretField("GitHub token", githubToken) { githubToken = it }
            Hint(
                "github.com → Settings → Developer settings → Personal access tokens. A fine-grained " +
                    "token with read-only access to public repos is enough. Without a token GitHub allows " +
                    "10 searches a minute and no code search."
            )
            SecretField("Anthropic API key", anthropicKey) { anthropicKey = it }
            Hint(
                "console.anthropic.com → API keys. Used only to plan the searches: one Claude call per " +
                    "sweep. Leave blank to always use the free keyword plan."
            )
            OutlinedTextField(
                value = model,
                onValueChange = { model = it },
                label = { Text("Claude model") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Hint("Default claude-sonnet-5-5. claude-haiku-5-5 is cheaper.")
            OutlinedTextField(
                value = max,
                onValueChange = { v -> max = v.filter { it.isDigit() } },
                label = { Text("Stop after this many results per type (0 = never)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            Hint(
                "Default 0: every sweep fetches all results. GitHub serves up to about 3,000 results " +
                    "a minute (30 calls of 100), so a 300,000-result search takes around 100 minutes. " +
                    "Set a number here only if you want sweeps to stop early."
            )
            Button(
                onClick = {
                    settings.githubToken = githubToken
                    settings.anthropicKey = anthropicKey
                    settings.claudeModel = model
                    settings.maxPerScope = max.toIntOrNull() ?: 0
                    onBack()
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Save") }
            Hint(
                "Keys stay in this app's private storage on your phone and are sent only to " +
                    "api.github.com and api.anthropic.com."
            )
        }
    }
}

@Composable
private fun SecretField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

fun openUrl(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

fun shareCsv(context: Context, items: List<ResultItem>) {
    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
    val file = File(dir, "gitsweep-${System.currentTimeMillis()}.csv")
    file.writeText(Csv.build(items))
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/csv")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "Export results"))
}
