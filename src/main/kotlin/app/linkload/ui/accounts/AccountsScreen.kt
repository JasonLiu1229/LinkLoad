package app.linkload.ui.accounts

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.linkload.core.accounts.AccountInfo
import app.linkload.core.accounts.AccountStore
import app.linkload.core.accounts.ConnectException
import app.linkload.core.accounts.SIGN_IN_BROWSERS
import app.linkload.core.accounts.SITE_AUTH
import app.linkload.core.drive.GoogleDrive
import app.linkload.core.model.Platform
import app.linkload.core.platform.Os
import app.linkload.core.storage.Settings
import app.linkload.core.util.Format
import app.linkload.ui.components.ChoiceChips
import app.linkload.ui.components.SectionLabel
import app.linkload.ui.components.TipIconButton
import app.linkload.ui.theme.AppIcons
import app.linkload.ui.theme.Corner
import app.linkload.ui.theme.LocalIsDark
import app.linkload.ui.theme.Mono
import app.linkload.ui.theme.PageWidth
import app.linkload.ui.theme.PlatformColors
import app.linkload.ui.theme.Space
import java.awt.FileDialog
import java.awt.Frame
import java.nio.file.Path
import kotlinx.coroutines.launch

/** Why each site might need a sign-in (shown on its card). */
private val WHY = mapOf(
    Platform.INSTAGRAM to "Needed for almost everything on Instagram.",
    Platform.TIKTOK to "Helps with private, age-restricted or region-limited TikToks.",
    Platform.X to "For sensitive or protected posts.",
    Platform.YOUTUBE to "Only for age-restricted or members-only videos. Can trigger extra checks, so connect only if you need it.",
    Platform.TWITCH to "For subscriber-only VODs.",
)

private val ORDER = listOf(Platform.INSTAGRAM, Platform.TIKTOK, Platform.X, Platform.YOUTUBE, Platform.TWITCH)

@Composable
fun AccountsScreen(
    accounts: AccountStore,
    drive: GoogleDrive,
    settings: Settings,
    onChangeSettings: ((Settings) -> Settings) -> Unit,
    onOpenUrl: (String) -> Unit,
    onMessage: (String, Boolean) -> Unit,
    onConnect: (Platform) -> Unit,
) {
    val connected by accounts.accounts.collectAsState()
    val driveToken by drive.token.collectAsState()
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Space.xxl, vertical = Space.xl), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = PageWidth).fillMaxWidth()) {
            Text("Accounts", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(Space.s))
            Text(
                "Connect the sites that need you signed in. LinkLoad never sees your password: it reuses the session your browser " +
                    "already has and keeps only that site's cookies, privately on this computer.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(Space.xl))
            SectionLabel("Websites")
            Spacer(Modifier.height(Space.s))
            Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
                ORDER.forEach { p ->
                    SiteCard(
                        platform = p,
                        info = connected[p]?.takeIf { accounts.isConnected(p) },
                        onConnect = { onConnect(p) },
                        onDisconnect = { accounts.disconnect(p); onMessage("Disconnected ${p.displayName}", false) },
                    )
                }
            }

            Spacer(Modifier.height(Space.xl))
            SectionLabel("Cloud storage")
            Spacer(Modifier.height(Space.s))
            DriveCard(
                email = driveToken?.email,
                connected = driveToken != null,
                settings = settings,
                configured = drive.isConfigured,
                onChangeSettings = onChangeSettings,
                onOpenUrl = onOpenUrl,
                onConnect = {
                    scope.launch {
                        try {
                            val email = drive.connect(onOpenUrl)
                            onMessage("Google Drive connected ($email)", false)
                        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                            onMessage("Google sign-in timed out. Try again.", true)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            onMessage(e.message ?: "Couldn't connect Google Drive.", true)
                        }
                    }
                },
                onDisconnect = { drive.disconnect(); onMessage("Google Drive disconnected", false) },
            )
        }
    }
}

@Composable
private fun CardSurface(content: @Composable () -> Unit) {
    Surface(
        shape = Corner.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(),
    ) { Box(Modifier.padding(Space.l)) { content() } }
}

@Composable
private fun SiteCard(platform: Platform, info: AccountInfo?, onConnect: () -> Unit, onDisconnect: () -> Unit) = CardSurface {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(PlatformColors.of(platform, LocalIsDark.current).copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(14.dp).clip(CircleShape).background(PlatformColors.of(platform, LocalIsDark.current)))
        }
        Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(platform.displayName, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.width(Space.s))
                StatusPill(info != null)
            }
            Text(WHY[platform].orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (info != null) {
                val source = if (info.source == "file") "cookies.txt file" else info.source.replaceFirstChar(Char::uppercase)
                val expiry = info.expiresAt?.let { exp ->
                    val days = (exp * 1000 - System.currentTimeMillis()) / 86_400_000
                    if (days < 0) " · sign-in expired, reconnect" else " · expires in $days day${if (days == 1L) "" else "s"}"
                }.orEmpty()
                Text("From $source on ${Format.shortDate(info.connectedAt)}$expiry", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (info != null) {
            TextButton(onClick = onDisconnect) { Text("Disconnect") }
            OutlinedButton(onClick = onConnect, shape = Corner.medium) { Text("Reconnect") }
        } else {
            FilledTonalButton(onClick = onConnect, shape = Corner.medium) { Text("Connect") }
        }
    }
}

@Composable
private fun StatusPill(connected: Boolean) {
    Surface(
        shape = Corner.pill,
        color = if (connected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Text(
            if (connected) "Connected" else "Not connected",
            style = MaterialTheme.typography.labelSmall,
            color = if (connected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Space.s, vertical = Space.xs),
        )
    }
}

@Composable
private fun DriveCard(
    email: String?,
    connected: Boolean,
    settings: Settings,
    configured: Boolean,
    onChangeSettings: ((Settings) -> Settings) -> Unit,
    onOpenUrl: (String) -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
) = CardSurface {
    var showSetup by remember { mutableStateOf(!configured) }
    var clientId by remember(settings.driveClientId) { mutableStateOf(settings.driveClientId) }
    var secret by remember(settings.driveClientSecret) { mutableStateOf(settings.driveClientSecret) }
    var folder by remember(settings.driveFolder) { mutableStateOf(settings.driveFolder) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.tertiaryContainer), contentAlignment = Alignment.Center) {
                Icon(AppIcons.Cloud, null, tint = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(Space.m))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Google Drive", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.width(Space.s))
                    StatusPill(connected)
                }
                Text(
                    if (connected) "Signed in as ${email ?: "your Google account"}. LinkLoad can only see the files it uploads."
                    else "Upload your downloads to a folder in your Drive.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (connected) TextButton(onClick = onDisconnect) { Text("Disconnect") }
            else FilledTonalButton(onClick = onConnect, enabled = configured, shape = Corner.medium) { Text("Connect") }
        }

        if (connected) {
            Spacer(Modifier.height(Space.m))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Spacer(Modifier.height(Space.s))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Upload every download automatically", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Switch(settings.driveAutoUpload, { v -> onChangeSettings { it.copy(driveAutoUpload = v) } })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(folder, { folder = it }, label = { Text("Drive folder") }, singleLine = true, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(Space.s))
                TextButton(onClick = { onChangeSettings { it.copy(driveFolder = folder.trim().ifBlank { "LinkLoad" }) } }, enabled = folder != settings.driveFolder) { Text("Save") }
            }
        }

        Spacer(Modifier.height(Space.s))
        TextButton(onClick = { showSetup = !showSetup }) {
            Text(if (showSetup) "Hide Google setup" else if (configured) "Google setup" else "Set up Google access (one time)")
        }
        AnimatedVisibility(showSetup) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                Text(
                    "Google requires each app to have its own access key. It's free and takes about 5 minutes:\n" +
                        "1. Open Google Cloud Console and create a project.\n" +
                        "2. Enable the \"Google Drive API\".\n" +
                        "3. Under \"Google Auth Platform\", set up the consent screen (External) and add yourself as a test user.\n" +
                        "4. Create an OAuth client of type \"Desktop app\" and paste its client ID and secret below.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { onOpenUrl("https://console.cloud.google.com/apis/credentials") }) {
                    Icon(AppIcons.OpenInNew, null, Modifier.size(16.dp)); Spacer(Modifier.width(Space.s)); Text("Open Google Cloud Console")
                }
                OutlinedTextField(clientId, { clientId = it.trim() }, label = { Text("Client ID") }, singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(secret, { secret = it.trim() }, label = { Text("Client secret") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                Row {
                    Button(
                        onClick = { onChangeSettings { it.copy(driveClientId = clientId, driveClientSecret = secret) } },
                        enabled = clientId.isNotBlank() && secret.isNotBlank() && (clientId != settings.driveClientId || secret != settings.driveClientSecret),
                        shape = Corner.medium,
                    ) { Text("Save keys") }
                }
            }
        }
    }
}

/** Dialog content for connecting one website. */
@Composable
fun ConnectSiteDialog(
    platform: Platform,
    accounts: AccountStore,
    onOpenUrl: (String) -> Unit,
    onDone: (AccountInfo) -> Unit,
    onClose: () -> Unit,
) {
    val browsers = SIGN_IN_BROWSERS.filter { it != "safari" || Os.isMac }
    var browser by remember { mutableStateOf("firefox") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val auth = SITE_AUTH.getValue(platform)

    fun run(block: suspend () -> AccountInfo) {
        busy = true; error = null
        scope.launch {
            try {
                onDone(block())
            } catch (e: ConnectException) {
                error = e.message
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Couldn't connect."
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.widthIn(min = 480.dp, max = 560.dp).padding(Space.xl)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Connect ${platform.displayName}", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TipIconButton(AppIcons.Close, "Close", onClose)
        }
        Spacer(Modifier.height(Space.l))

        Step(1, "Sign in to ${platform.displayName} in your browser") {
            OutlinedButton(onClick = { onOpenUrl(auth.loginUrl) }, shape = Corner.medium) {
                Icon(AppIcons.OpenInNew, null, Modifier.size(16.dp)); Spacer(Modifier.width(Space.s)); Text("Open ${auth.domains.first()}")
            }
        }
        Spacer(Modifier.height(Space.l))
        Step(2, "Pick the browser you signed in with") {
            ChoiceChips(browsers, browser, { it.replaceFirstChar(Char::uppercase) + if (it == "firefox") " (recommended)" else "" }, { browser = it })
            if (Os.isWindows && browser != "firefox") {
                Spacer(Modifier.height(Space.s))
                Text(
                    "Chrome-based browsers protect their sign-in data on Windows, so this may fail. Closing the browser first can help; Firefox works best.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
        }
        Spacer(Modifier.height(Space.xl))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { run { accounts.connectFromBrowser(platform, browser) } }, enabled = !busy, shape = Corner.medium, modifier = Modifier.height(44.dp)) {
                if (busy) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary); Spacer(Modifier.width(Space.s)) }
                Text("Connect")
            }
            Spacer(Modifier.width(Space.m))
            TextButton(
                onClick = { chooseCookiesFile()?.let { f -> run { accounts.importCookiesFile(platform, f) } } },
                enabled = !busy,
            ) { Text("Or import a cookies.txt file…") }
        }
        error?.let {
            Spacer(Modifier.height(Space.m))
            Surface(shape = Corner.small, color = MaterialTheme.colorScheme.errorContainer) {
                Text(it, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(Space.m))
            }
        }
        Spacer(Modifier.height(Space.m))
        Text(
            "Only ${platform.displayName}'s cookies are kept, in a private file on this computer. Disconnect any time.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Step(n: Int, title: String, content: @Composable () -> Unit) {
    Row {
        Box(Modifier.size(26.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            Text("$n", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(Space.s))
            content()
        }
    }
}

/** Native "open file" dialog for a cookies.txt export. */
private fun chooseCookiesFile(): Path? {
    val dialog = FileDialog(null as Frame?, "Choose a cookies.txt file", FileDialog.LOAD)
    dialog.setFilenameFilter { _, name -> name.endsWith(".txt", ignoreCase = true) }
    dialog.isVisible = true
    val file = dialog.file ?: return null
    return Path.of(dialog.directory ?: "", file)
}
