
@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class
)

package com.smartscheduler

import android.app.*
import android.content.*
import android.net.Uri
import android.os.*
import android.provider.OpenableColumns
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.room.withTransaction
import kotlinx.coroutines.*
import java.io.File
import java.util.*

class MainActivity : ComponentActivity() {
    private var openId by mutableLongStateOf(-1)
    private var resumes by mutableIntStateOf(0)

    override fun onResume() {
        super.onResume()
        resumes++
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge(
            androidx.activity.SystemBarStyle.dark(0),
            androidx.activity.SystemBarStyle.light(0, 0)
        )
        if (b == null) openId = intent.getLongExtra("id", -1)

        setContent {
            AppTheme {
                Surface(Modifier.fillMaxSize()) {
                    Home(openId, resumes) { openId = -1 }
                }
            }
        }
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        openId = i.getLongExtra("id", -1)
    }
}

private fun fileName(c: Context, u: Uri): String =
    runCatching {
        c.contentResolver.query(
            u,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull()
        ?.replace('/', '_')
        ?.takeUnless { it == "." || it == ".." || it.isBlank() }
        ?: "file"

private suspend fun save(
    c: Context,
    m: Message,
    uris: List<Uri>,
    kept: List<String>,
    replace: Long
): Long = withContext(NonCancellable + Dispatchers.IO) {

    val dir = File(c.filesDir, "att/${UUID.randomUUID()}")
    var removed = emptyList<Attachment>()

    var status = m.status
    val id = try {
        val old = kept.map {
            Attachment(
                messageId = 0,
                mime = it.substringBefore('|'),
                path = it.substringAfter('|')
            )
        }

        require(old.all { File(it.path).exists() }) {
            "An old attachment no longer exists"
        }

        val files = old + uris.mapIndexed { n, u ->
            val f = File(dir, "$n/${fileName(c, u)}")
            f.parentFile!!.mkdirs()

            val input = c.contentResolver.openInputStream(u)
                ?: error("Cannot read ${f.name}")

            input.use { i ->
                f.outputStream().use { i.copyTo(it) }
            }

            Attachment(
                messageId = 0,
                path = f.path,
                mime = c.contentResolver.getType(u)
                    ?: "application/octet-stream"
            )
        }

        Db.get(c).withTransaction {
            if (replace > 0) {
                status = statusForSave(m.status, "$replace" in handoffMarks(c))
                val current = Db.dao(c).get(replace)?.status

                check(
                    current == Status.DRAFT ||
                    current == Status.SCHEDULED ||
                    current == Status.PAUSED
                ) {
                    "Message already triggered"
                }

                removed = Db.dao(c).files(replace)
                Db.dao(c).replace(m.copy(id = replace, status = status), files)
                replace
            } else Db.dao(c).create(m, files)
        }

    } catch (e: Exception) {
        dir.deleteRecursively()
        throw e
    }

    if (replace > 0) {
        cancelAlarm(c, replace)
        c.getSystemService(NotificationManager::class.java).cancel(replace.toInt())
    }
    cleanup(c, removed)

    if (status == Status.SCHEDULED) {
        setAlarm(c, m.copy(id = id))
    }
    id
}

private suspend fun close(
    c: Context,
    id: Long,
    to: Status
) = withContext(NonCancellable + Dispatchers.IO) {

    if (move(c, id, to)) {
        cancelAlarm(c, id)
        c.getSystemService(NotificationManager::class.java)
            .cancel(id.toInt())
        cleanup(c, Db.dao(c).files(id))
    }
}

@Composable
fun Home(
    openId: Long,
    resumes: Int,
    opened: () -> Unit
) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()

    // FIX 1: Notification and exact alarm status
    val notificationsOff =
        Build.VERSION.SDK_INT >= 24 &&
        !c.getSystemService(NotificationManager::class.java)
            .areNotificationsEnabled()

    val exactOff =
        Build.VERSION.SDK_INT >= 31 &&
        !c.getSystemService(AlarmManager::class.java)
            .canScheduleExactAlarms()

    val list by remember {
        Db.dao(c).all()
    }.collectAsState(emptyList())

    var name by rememberSaveable { mutableStateOf("") }
    var phone by rememberSaveable { mutableStateOf("91") }
    var text by rememberSaveable { mutableStateOf("") }
    var at by rememberSaveable { mutableLongStateOf(0) }
    var uris by rememberSaveable {
        mutableStateOf(arrayListOf<Uri>())
    }
    var repeat by rememberSaveable { mutableStateOf("NONE") }
    var replace by rememberSaveable { mutableLongStateOf(0) }
    var kept by rememberSaveable {
        mutableStateOf(arrayListOf<String>())
    }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("ALL") }

    val history by remember {
        Db.dao(c).history()
    }.collectAsState(emptyList())

    val contact = rememberLauncherForActivityResult(
        StartActivityForResult()
    ) { r ->
        val phoneData =
            android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER
        val label =
            android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME

        r.data?.data?.let { u ->
            runCatching {
                c.contentResolver.query(
                    u,
                    arrayOf(label, phoneData),
                    null,
                    null,
                    null
                )?.use {
                    if (it.moveToFirst()) {
                        name = it.getString(0)
                        phone = it.getString(1)
                            .filter(Char::isDigit)
                            .trimStart('0')
                        toast(c, "Check the country code")
                    }
                }
            }.onFailure {
                toast(c, "Could not read contact")
            }
        }
    }

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(sendMode(c)) }
    var quiet by remember { mutableStateOf(quietReminders(c)) }
    var rules by remember { mutableStateOf(handoffRules(c)) }
    var editRules by remember { mutableStateOf(false) }
    var marks by remember(resumes) { mutableStateOf(handoffMarks(c)) }
    var later by remember(resumes) { mutableStateOf(false) }
    // Title, warning and what to do if the user continues.
    var warning by remember { mutableStateOf<Triple<String, String, () -> Unit>?>(null) }
    // Re-read whenever the user returns from a system settings page.
    val serviceOn = remember(resumes) { accessibilityOn(c) }
    val batteryOk = remember(resumes) { c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName) }
    var contactsOk by remember(resumes) { mutableStateOf(c.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) == android.content.pm.PackageManager.PERMISSION_GRANTED) }
    val askContacts = rememberLauncherForActivityResult(RequestPermission()) { contactsOk = it }
    val lastEvent = remember(resumes) { prefs(c).getLong("lastEvent", 0) }
    var consent by remember { mutableStateOf(false) }
    if (consent) AlertDialog(
        onDismissRequest = { consent = false },
        title = { Text("Allow accessibility access?") },
        text = { Text("In Automatic mode this service reads WhatsApp's screen and taps Send for messages you scheduled. It runs only for WhatsApp and stores no screen content. Sending is not guaranteed and WhatsApp may restrict automated use.") },
        confirmButton = { TextButton({
            consent = false
            runCatching { c.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }) { Text("I agree") } },
        dismissButton = { TextButton({ consent = false }) { Text("Not now") } }
    )

    val pick = rememberLauncherForActivityResult(
        OpenMultipleDocuments()
    ) { it: List<Uri> ->
        uris = ArrayList((uris + it).distinct())
    }

    val notify = rememberLauncherForActivityResult(
        RequestPermission()
    ) {}

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) {
            notify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(resumes) {
        withContext(Dispatchers.IO) {
            runCatching {
                recoverSends(c)
                recoverHandoffs(c)
                Db.dao(c).pending().forEach {
                    setAlarm(c, it)
                }
            }
        }
    }

    val port = AlarmHandoffPort(c)

    fun handOff(id: Long) = scope.launch {
        runCatching {
            val m = Db.dao(c).get(id) ?: return@launch
            startHandoff(m, Db.dao(c).files(id).isNotEmpty(), System.currentTimeMillis(), rules, port)
                ?.let { toast(c, it) }
            marks = handoffMarks(c)
        }.onFailure { toast(c, "Handoff failed. Check the message status") }
    }

    fun answer(id: Long, scheduled: Boolean) {
        scope.launch {
            runCatching {
                val m = Db.dao(c).get(id)
                if (m != null) handoffAnswer(m.status, scheduled)?.let { close(c, id, it) }
                clearHandoff(c, id)
                marks = handoffMarks(c)
            }.onFailure { toast(c, "Update failed") }
        }
    }

    fun guarded(marked: Boolean, title: String, run: () -> Unit) {
        if (marked) warning = Triple(title, DOUBLE_SEND_WARNING, run) else run()
    }

    warning?.let { (title, body, proceed) ->
        AlertDialog(
            onDismissRequest = { warning = null },
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = { TextButton({ warning = null; proceed() }) { Text("Continue") } },
            dismissButton = { TextButton({ warning = null }) { Text("Go back") } }
        )
    }

    // Shown on every return or restart until answered.
    val waiting = list.filter { "${it.id}" in marks && (it.status == Status.DRAFT || it.status == Status.PAUSED) }
    (waiting.firstOrNull { it.id == prefs(c).getLong("ask", -1) } ?: waiting.firstOrNull())?.takeIf { !later }?.let { m ->
        AlertDialog(
            onDismissRequest = { later = true },
            title = { Text("Did you schedule it in WhatsApp?") },
            text = { Text("To ${m.name.ifBlank { "+${m.phone}" }} for ${whenText(m.at)}. This app cannot check WhatsApp. If unsure, look at the chat's scheduled messages. \"Not scheduled\" keeps it as a Draft, and nothing will be sent by this app.") },
            confirmButton = { TextButton({ answer(m.id, true) }) { Text("Scheduled in WhatsApp") } },
            dismissButton = { TextButton({ answer(m.id, false) }) { Text("Not scheduled") } }
        )
    }

    if (editRules) {
        var min by remember { mutableStateOf("${rules.minMinutes}") }
        var days by remember { mutableStateOf("${rules.maxDays}") }
        AlertDialog(
            onDismissRequest = { editRules = false },
            title = { Text("WhatsApp time limits") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Only what this app checks before opening WhatsApp. Minimum minutes, then maximum days.")
                    Field(min, "Minimum minutes") { min = it.filter(Char::isDigit) }
                    Field(days, "Maximum days") { days = it.filter(Char::isDigit) }
                }
            },
            confirmButton = { TextButton({
                setHandoffRules(c, min.toLongOrNull() ?: 10, days.toLongOrNull() ?: 14)
                rules = handoffRules(c)
                editRules = false
            }) { Text("Save") } },
            dismissButton = { TextButton({ editRules = false }) { Text("Cancel") } }
        )
    }

    fun send(id: Long) = scope.launch {
        try {
            val m = Db.dao(c).get(id) ?: return@launch

            if (m.status != Status.AWAITING_CONFIRMATION) {
                return@launch
            }

            val files = Db.dao(c).files(id)

            if (files.all { File(it.path).exists() }) {
                openWhatsApp(c, m, files)
            } else {
                close(c, id, Status.FAILED)
                toast(
                    c,
                    "Attachment missing. Use Duplicate and add it again."
                )
            }
        } catch (e: Exception) {
            toast(c, "Could not load message")
        }
    }

    LaunchedEffect(openId) {
        if (openId >= 0) {
            send(openId)
            opened()
        }
    }

    fun fill(m: Message, edit: Boolean) = scope.launch {
        kept = ArrayList(
            Db.dao(c).files(m.id)
                .filter { File(it.path).exists() }
                .map { "${it.mime}|${it.path}" }
        )

        name = m.name
        phone = m.phone
        text = m.text
        repeat = m.repeat
        uris = arrayListOf()
        at = if (edit) m.at else 0
        replace = if (edit) m.id else 0

        toast(c, "Loaded into the form")
    }

    fun submit(draft: Boolean) {
        val handoff = !draft && mode == SendMode.WHATSAPP
        val ok = draft || (
            validPhone(phone) &&
            (
                text.isNotBlank() ||
                uris.isNotEmpty() ||
                kept.isNotEmpty()
            ) &&
            (handoff || at > System.currentTimeMillis())
        )

        if (!ok) {
            toast(c, "Check number, content and future time")
            return
        }

        if (handoff) {
            val candidate = Message(name = name, phone = phone, text = text, at = at, repeat = repeat, status = Status.DRAFT)
            val problem = handoffProblem(candidate, uris.isNotEmpty() || kept.isNotEmpty(), System.currentTimeMillis(), rules)
                ?: if (canScheduleInWhatsApp(c)) null else "Regular WhatsApp is needed (not WhatsApp Business)"
            if (problem != null) {
                toast(c, problem)
                return
            }
        }

        busy = true

        scope.launch {
            try {
                val id = save(
                    c,
                    Message(
                        name = name,
                        phone = phone,
                        text = text,
                        at = at,
                        repeat = repeat,
                        anchor = at,
                        status = if (draft || handoff) Status.DRAFT
                            else Status.SCHEDULED
                    ),
                    uris,
                    kept,
                    replace
                )

                text = ""
                uris = arrayListOf()
                kept = arrayListOf()
                at = 0
                replace = 0
                repeat = "NONE"
                tab = 1
                if (!draft && !handoff && "$id" in handoffMarks(c))
                    toast(c, "Kept as Draft: answer whether you scheduled it in WhatsApp")
                if (handoff) handOff(id)

            } catch (e: Exception) {
                toast(c, "Could not save: ${e.message}")
            }

            busy = false
        }
    }

    fun chooseTime() {
        val k = Calendar.getInstance()

        DatePickerDialog(
            c,
            { _, y, mo, d ->
                TimePickerDialog(
                    c,
                    { _, h, min ->
                        k.set(y, mo, d, h, min, 0)
                        at = k.timeInMillis
                    },
                    k[Calendar.HOUR_OF_DAY],
                    k[Calendar.MINUTE],
                    DateFormat.is24HourFormat(c)
                ).show()
            },
            k[Calendar.YEAR],
            k[Calendar.MONTH],
            k[Calendar.DAY_OF_MONTH]
        ).show()
    }

    val card: @Composable (Message) -> Unit = { m ->
        var menu by remember { mutableStateOf(false) }
        val marked = "${m.id}" in marks
        val open = m.status in listOf(Status.DRAFT, Status.SCHEDULED, Status.PAUSED)
        val handedOff = m.status == Status.SCHEDULED_IN_WHATSAPP_UNVERIFIED

        Panel {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Avatar(m.name.ifBlank { "+" })

                Column(Modifier.weight(1f)) {
                    Text(
                        m.name.ifBlank { "+${m.phone}" },
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        "+${m.phone}",
                        style = MaterialTheme.typography.bodySmall
                    )

                    if (m.text.isNotBlank()) {
                        Text(m.text, maxLines = 2)
                    }

                    Text(
                        whenText(m.at) +
                            if (m.repeat == "NONE") ""
                            else ", ${m.repeat.lowercase()}",
                        style = MaterialTheme.typography.labelMedium
                    )
                }

                Column(horizontalAlignment = Alignment.End) {
                    StatusPill(m.status)

                    Box {
                        TextButton({ menu = true }) {
                            Text(
                                "⋮",
                                style = MaterialTheme.typography.titleLarge
                            )
                        }

                        DropdownMenu(menu, { menu = false }) {
                            @Composable
                            fun action(t: String, run: () -> Unit) {
                                DropdownMenuItem(
                                    text = { Text(t) },
                                    onClick = {
                                        menu = false
                                        run()
                                    }
                                )
                            }

                            if (
                                m.status in listOf(
                                    Status.DRAFT,
                                    Status.SCHEDULED,
                                    Status.PAUSED
                                )
                            ) {
                                action("Edit") {
                                    guarded(marked, "Edit this message?") {
                                        tab = 3
                                        fill(m, true)
                                    }
                                }
                            }

                            action("Duplicate") {
                                guarded(marked || handedOff, "Duplicate this message?") {
                                    tab = 3
                                    fill(m, false)
                                }
                            }

                            if (mode == SendMode.WHATSAPP && open) {
                                action("Schedule in WhatsApp") {
                                    guarded(marked, "Open WhatsApp again?") { handOff(m.id) }
                                }
                            }

                            if (m.status == Status.SCHEDULED) {
                                action("Pause") {
                                    scope.launch {
                                        if (move(c, m.id, Status.PAUSED)) {
                                            cancelAlarm(c, m.id)
                                        }
                                    }
                                }
                            }

                            if (m.status == Status.PAUSED) {
                                action("Resume") {
                                    guarded(marked, "Resume the app's schedule?") {
                                        scope.launch {
                                            if (!canResume(m, System.currentTimeMillis())) {
                                                toast(c, "Time has passed. Use Edit.")
                                            } else if (
                                                move(c, m.id, Status.SCHEDULED)
                                            ) {
                                                clearHandoff(c, m.id)
                                                setAlarm(c, m)
                                                marks = handoffMarks(c)
                                            }
                                        }
                                    }
                                }
                            }

                            if (handedOff) {
                                action("Stop tracking") {
                                    warning = Triple("Stop tracking?", STOP_TRACKING_WARNING) {
                                        scope.launch {
                                            runCatching {
                                                // Remembered so Duplicate still warns.
                                                markHandoff(c, m.id)
                                                marks = handoffMarks(c)
                                                close(c, m.id, Status.CANCELLED)
                                            }
                                                .onFailure { toast(c, "Update failed") }
                                        }
                                    }
                                }
                            } else if (m.status.canMoveTo(Status.CANCELLED)) {
                                action("Cancel") {
                                    val run: () -> Unit = {
                                        scope.launch {
                                            runCatching {
                                                close(c, m.id, Status.CANCELLED)
                                            }.onFailure {
                                                toast(c, "Cancel failed")
                                            }
                                        }
                                    }
                                    if (marked) warning = Triple("Cancel in this app only?", STOP_TRACKING_WARNING, run)
                                    else run()
                                }
                            }
                        }
                    }
                }
            }

            if (handedOff) {
                Text(
                    "Not checked by this app. Manage or cancel it in WhatsApp.",
                    style = MaterialTheme.typography.bodySmall
                )
            }

            if (marked && (m.status == Status.DRAFT || m.status == Status.PAUSED)) {
                Text(STOP_TRACKING_WARNING, style = MaterialTheme.typography.bodySmall)
                FlowRow {
                    Button({ answer(m.id, true) }) {
                        Text("Scheduled in WhatsApp")
                    }

                    TextButton({ answer(m.id, false) }) {
                        Text(if (m.status == Status.PAUSED) "Not scheduled: return to Draft" else "Not scheduled")
                    }
                }
            }

            if (m.status == Status.AWAITING_CONFIRMATION) {
                Row {
                    Button({ send(m.id) }) {
                        Text("Open WhatsApp")
                    }

                    TextButton({
                        scope.launch {
                            runCatching {
                                close(c, m.id, Status.UNVERIFIED)
                            }.onFailure {
                                toast(c, "Update failed")
                            }
                        }
                    }) {
                        Text("Done (unverified)")
                    }
                }
            }
        }
    }

    fun newMessage() {
        if (replace > 0) {
            name = ""
            phone = "91"
            text = ""
            at = 0
            repeat = "NONE"
            uris = arrayListOf()
            kept = arrayListOf()
            replace = 0
        }
        tab = 3
    }

    fun system(action: String, own: Boolean = false) {
        val i = Intent(action).putExtra(
            android.provider.Settings.EXTRA_APP_PACKAGE,
            c.packageName
        )

        if (own) {
            i.data = Uri.parse("package:${c.packageName}")
        }

        runCatching {
            c.startActivity(i)
        }.onFailure {
            toast(c, "Not available on this phone")
        }
    }

    BackHandler(tab == 3) {
        tab = 0
    }

    Scaffold(
        topBar = {
            Header(
                listOf(
                    "Smart Message\nScheduler",
                    "Messages",
                    "Activity",
                    if (replace > 0) "Edit Message" else "New Message",
                    "Settings"
                )[tab],
                if (tab == 0) "Schedule. Automate. Relax." else null,
                if (tab == 3) ({ tab = 0 }) else null
            )
        },

        bottomBar = {
            if (tab != 3) {
                NavigationBar(containerColor = Color.White) {
                    listOf(
                        Triple(0, "Home", Ic.home),
                        Triple(1, "Messages", Ic.chat),
                        Triple(2, "Activity", Ic.clock),
                        Triple(4, "Settings", Ic.gear)
                    ).forEach { (i, l, path) ->
                        NavigationBarItem(
                            selected = tab == i,
                            onClick = { tab = i },
                            icon = { Symbol(path) },
                            label = { Text(l) }
                        )
                    }
                }
            }
        },

        floatingActionButton = {
            if (tab == 1) {
                FloatingActionButton(
                    { newMessage() },
                    containerColor = MaterialTheme.colorScheme.primary
                ) {
                    Symbol(Ic.plus, Color.White)
                }
            }
        }

    ) { pad ->

        Box(
            Modifier
                .fillMaxSize()
                .padding(pad)
                .consumeWindowInsets(pad)
                .imePadding(),
            contentAlignment = Alignment.TopCenter
        ) {

            val page = Modifier
                .widthIn(max = 600.dp)
                .fillMaxSize()

            val gap = Arrangement.spacedBy(12.dp)

            if (tab == 3) {

                Column(
                    page
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = gap
                ) {

                    Section("Recipient")

                    Entry(
                        Ic.user,
                        "Select contact",
                        name.ifBlank { "Choose from your phone" }
                    ) {
                        runCatching {
                            contact.launch(
                                Intent(
                                    Intent.ACTION_PICK,
                                    android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI
                                )
                            )
                        }.onFailure {
                            toast(c, "No contacts app")
                        }
                    }

                    Field(name, "Name") {
                        name = it
                    }

                    Field(phone, "Number with country code") {
                        phone = it.filter(Char::isDigit)
                    }

                    Section("Message")

                    Field(text, "Message (${text.length})", 4) {
                        text = it
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {

                        // FIX 2: Correct InputChip syntax
                        kept.forEach { k ->
                            InputChip(
                                selected = false,
                                onClick = {
                                    kept = ArrayList(kept - k)
                                },
                                label = {
                                    Text(k.substringAfterLast('/') + "  ✕")
                                }
                            )
                        }

                        uris.forEach { u ->
                            InputChip(
                                selected = false,
                                onClick = {
                                    uris = ArrayList(uris - u)
                                },
                                label = {
                                    Text(fileName(c, u) + "  ✕")
                                }
                            )
                        }

                        OutlinedButton({
                            pick.launch(arrayOf("*/*"))
                        }) {
                            Symbol(Ic.plus)
                            Text(" Attach")
                        }
                    }

                    Section("When")

                    Row(horizontalArrangement = gap) {
                        val d = java.util.Date(at)

                        OutlinedButton(
                            { chooseTime() },
                            Modifier.weight(1f)
                        ) {
                            Text(
                                if (at == 0L) "Date"
                                else DateFormat.getMediumDateFormat(c).format(d)
                            )
                        }

                        OutlinedButton(
                            { chooseTime() },
                            Modifier.weight(1f)
                        ) {
                            Text(
                                if (at == 0L) "Time"
                                else DateFormat.getTimeFormat(c).format(d)
                            )
                        }
                    }

                    Section("Repeat")

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            "NONE" to "Once",
                            "DAILY" to "Daily",
                            "WEEKLY" to "Weekly",
                            "MONTHLY" to "Monthly"
                        ).forEach { (v, l) ->
                            Pill(l, repeat == v) {
                                repeat = v
                            }
                        }
                    }

                    if (busy) {
                        LinearProgressIndicator(
                            Modifier.fillMaxWidth()
                        )
                    }

                    Button(
                        { submit(false) },
                        Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        enabled = !busy
                    ) {
                        Symbol(Ic.clock, Color.White)
                        Text(
                            if (replace > 0) "  Save Changes"
                            else if (mode == SendMode.WHATSAPP) "  Open in WhatsApp to schedule"
                            else "  Schedule Message"
                        )
                    }

                    FilledTonalButton(
                        { submit(true) },
                        Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        enabled = !busy
                    ) {
                        Text("Save Draft")
                    }
                }

            } else key(tab) {

                LazyColumn(
                    page,
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = gap
                ) {

                    if (tab == 0) {

                        if (notificationsOff) {
                            item {
                                Notice(
                                    "Notifications are off. Turn them on in Settings."
                                )
                            }
                        }

                        if (exactOff) {
                            item {
                                Notice(
                                    "Reminders may be late. Allow exact alarms in Settings."
                                )
                            }
                        }

                        item {
                            Column(verticalArrangement = gap) {
                                Row(horizontalArrangement = gap) {
                                    Stat(
                                        "Scheduled",
                                        list.count {
                                            it.status == Status.SCHEDULED
                                        },
                                        Ic.clock,
                                        Teal,
                                        Modifier.weight(1f)
                                    )

                                    Stat(
                                        "Drafts",
                                        list.count {
                                            it.status == Status.DRAFT
                                        },
                                        Ic.chat,
                                        Color(0xFF1976D2),
                                        Modifier.weight(1f)
                                    )
                                }

                                Row(horizontalArrangement = gap) {
                                    Stat(
                                        "Sent",
                                        list.count {
                                            it.status == Status.SENT
                                        },
                                        Ic.check,
                                        Teal,
                                        Modifier.weight(1f)
                                    )

                                    Stat(
                                        "Failed",
                                        list.count {
                                            it.status == Status.FAILED
                                        },
                                        Ic.alert,
                                        Color(0xFFE53935),
                                        Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        val ready = list.filter {
                            it.status == Status.AWAITING_CONFIRMATION
                        }

                        if (ready.isNotEmpty()) {
                            item { Section("Ready to send") }
                        }

                        items(ready, key = { it.id }) {
                            card(it)
                        }

                        item {
                            Row(
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(Modifier.weight(1f)) {
                                    Section("Upcoming Messages")
                                }
                                TextButton({ tab = 1 }) {
                                    Text("View All")
                                }
                            }
                        }

                        val next = list
                            .filter {
                                it.status == Status.SCHEDULED ||
                                it.status == Status.SCHEDULED_IN_WHATSAPP_UNVERIFIED && it.at > System.currentTimeMillis()
                            }
                            .sortedBy { it.at }
                            .take(3)

                        if (next.isEmpty()) {
                            item {
                                Notice("Nothing scheduled yet.")
                            }
                        }

                        items(next, key = { it.id }) {
                            card(it)
                        }

                        item {
                            Button(
                                { newMessage() },
                                Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                            ) {
                                Symbol(Ic.plus, Color.White)
                                Text("  New Message")
                            }
                        }

                    } else if (tab == 1) {

                        item {
                            Field(query, "Search messages...") {
                                query = it
                            }
                        }

                        item {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                (listOf("ALL") + Status.entries.map {
                                    it.name
                                }).forEach { f ->
                                    Pill(label(f), filter == f) {
                                        filter = f
                                    }
                                }
                            }
                        }

                        val shown = list.filter {
                            (filter == "ALL" || it.status.name == filter) &&
                            "${it.name} ${it.phone} ${it.text}".contains(
                                query,
                                true
                            )
                        }

                        if (shown.isEmpty()) {
                            item {
                                Notice("No messages match.")
                            }
                        }

                        items(shown, key = { it.id }) {
                            card(it)
                        }

                    } else if (tab == 2) {

                        if (history.isEmpty()) {
                            item {
                                Notice(
                                    "Activity appears here after you save a message."
                                )
                            }
                        }

                        items(history, key = { it.id }) { h ->
                            Entry(
                                Ic.clock,
                                label(h.event.substringAfter("Created as ")),
                                "Message #${h.messageId}, ${whenText(h.time)}",
                                null
                            )
                        }

                    } else {

                        item { Section("Sending mode") }
                        item {
                            FlowRow(horizontalArrangement = gap, verticalArrangement = gap) {
                                Pill("Manual", mode == SendMode.MANUAL) { mode = SendMode.MANUAL; setSendMode(c, mode) }
                                Pill("Schedule in WhatsApp", mode == SendMode.WHATSAPP) { mode = SendMode.WHATSAPP; setSendMode(c, mode) }
                                Pill("Automatic (experimental)", mode == SendMode.AUTOMATIC) {
                                    if (mode != SendMode.AUTOMATIC) warning = Triple(
                                        "Turn on experimental Automatic mode?",
                                        "Not safe for uninterrupted use: it brings WhatsApp over your game or other app. It is untested, and WhatsApp's terms prohibit auto-messaging, so your account can be restricted or banned."
                                    ) { mode = SendMode.AUTOMATIC; setSendMode(c, mode) }
                                }
                            }
                        }
                        item {
                            Notice(when (mode) {
                                SendMode.MANUAL -> "You get a reminder and press Send yourself."
                                SendMode.WHATSAPP -> "You schedule inside WhatsApp. Text, one-time only. This app cannot verify, edit or cancel that schedule."
                                SendMode.AUTOMATIC -> "Experimental and interrupts other apps. Text only, phone unlocked and screen on."
                            })
                        }
                        item { Entry(Ic.clock, "WhatsApp time limits", "${rules.minMinutes} minutes to ${rules.maxDays} days") { editRules = true } }
                        item {
                            Entry(Ic.alert, "Quiet Manual reminders", if (quiet) "On: no sound or pop-up, easy to miss" else "Off") {
                                quiet = !quiet
                                setQuietReminders(c, quiet)
                            }
                        }
                        item { Entry(Ic.user, "Accessibility service", if (!serviceOn) "Off" else if (WhatsAppAccessibilityService.instance == null) "Enabled but not running: turn off and on" else "Running") { consent = true } }
                        item { Entry(Ic.chat, "Last WhatsApp event", if (lastEvent == 0L) "None received yet" else whenText(lastEvent), null) }
                        item { Entry(Ic.user, "Contacts (verify saved names)", if (contactsOk) "Allowed" else "Off: saved contacts are sent manually") {
                            if (contactsOk) system(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true)
                            else askContacts.launch(android.Manifest.permission.READ_CONTACTS)
                        } }
                        item {
                            Entry(Ic.alert, "Battery optimization", if (batteryOk) "Not optimized" else "Optimized (may delay)") {
                                system(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                            }
                        }
                        item { Section("App Preferences") }

                        item {
                            Entry(Ic.gear, "Theme", "Light", null)
                        }

                        item {
                            Entry(
                                Ic.alert,
                                "Notifications",
                                if (notificationsOff) "Off" else "On"
                            ) {
                                system(
                                    android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
                                )
                            }
                        }

                        item { Section("Auto Settings") }

                        item {
                            Entry(
                                Ic.check,
                                "Background activity",
                                "Autostart: cannot be read, check manually"
                            ) {
                                system(
                                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    true
                                )
                            }
                        }

                        if (Build.VERSION.SDK_INT >= 31) {
                            item {
                                Entry(
                                    Ic.clock,
                                    "Exact alarm",
                                    if (exactOff) "Off" else "On"
                                ) {
                                    system(
                                        android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                        true
                                    )
                                }
                            }
                        }

                        item { Section("About") }

                        item {
                            Entry(
                                Ic.chat,
                                "Smart Message Scheduler",
                                "Attachments use the file picker; no storage permission",
                                null
                            )
                        }
                    }
                }
            }
        }
    }
}
