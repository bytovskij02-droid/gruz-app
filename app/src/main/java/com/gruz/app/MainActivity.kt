package com.gruz.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.ktx.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.ktx.firestore
import com.google.firebase.ktx.Firebase
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToLong

data class PoolAccount(
    val docId: String = "",
    val login: String = "",
    val password: String = "",
    val isTaken: Boolean = false
)

data class WorkerContact(
    val login: String = "",
    val tpaLabel: String = "",
    val telegram: String = "",
    val phone: String = "",
    val metro: String = "",
    val rating: Double = 4.0,
    val isActive: Boolean = true
)

data class MovingOrder(
    val id: String = "",
    val title: String = "",
    val orderType: String = "HOURLY",
    val status: String = "NEW",
    val workersCount: Int = 2,
    val clientRatePerHour: Double = 0.0,
    val workerRatePerHour: Double = 0.0,
    val fixedCash: Double = 0.0,
    val workerFixedShare: Double = 0.0,
    val cardNumber: String = "",
    val adminEmail: String = "",
    val acceptedUsers: List<String> = emptyList(),
    val acceptLogs: List<String> = emptyList(),
    val createdAt: Long = 0L,
    val plannedStartTime: String = "",
    val startedAt: Long? = null,
    val finishedAt: Long? = null,
    val lockedHours: Double? = null
)

class MainActivity : AppCompatActivity() {

    private val supportTelegramUrl = "https://t.me/yuzikn"
    private val channelId = "gruz_orders_channel"

    private lateinit var auth: FirebaseAuth
    private lateinit var db: FirebaseFirestore

    private lateinit var rootLayout: LinearLayout
    private var drawerLayout: DrawerLayout? = null
    private lateinit var ordersListLayout: LinearLayout
    private lateinit var screenTitleView: TextView
    private var menuAvatarView: ImageView? = null

    private var ordersSub: ListenerRegistration? = null
    private var workersSub: ListenerRegistration? = null
    private var poolSub: ListenerRegistration? = null
    private var adminsSub: ListenerRegistration? = null

    private var ordersCache: List<MovingOrder> = emptyList()
    private var workersMap: Map<String, WorkerContact> = emptyMap()
    private var poolAccounts: List<PoolAccount> = emptyList()
    private var firestoreAdminsMap: Map<String, Boolean> = emptyMap()

    private var isSuperAdmin: Boolean = false
    private var isCurrentUserAdmin: Boolean = false
    private var activeTab: String = "ALL"

    private var initialSnapshotDone: Boolean = false
    private var knownOrderIds: MutableSet<String> = mutableSetOf()
    private var knownLogCount: MutableMap<String, Int> = mutableMapOf()
    private var notifCounter: Int = 1000

    private val postNotifLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) showToast("Уведомления отключены — включи в настройках телефона")
        }

    private val pickAvatarLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri != null) saveAvatarFromUri(uri)
        }

    private val tickHandler = Handler(Looper.getMainLooper())
    private val tickRunnable = object : Runnable {
        override fun run() {
            val hasRunningTimer = ordersCache.any { it.status == "IN_PROGRESS" && it.startedAt != null }
            if (auth.currentUser != null && ::ordersListLayout.isInitialized && hasRunningTimer) {
                renderOrdersList()
            }
            tickHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        auth = Firebase.auth
        db = Firebase.firestore

        createNotificationChannel()
        requestPostNotificationsIfNeeded()

        setupRootContainer()
        rebuildUi()
    }

    override fun onStart() {
        super.onStart()
        tickHandler.removeCallbacks(tickRunnable)
        tickHandler.post(tickRunnable)
    }

    override fun onStop() {
        super.onStop()
        tickHandler.removeCallbacks(tickRunnable)
    }

    override fun onDestroy() {
        super.onDestroy()
        removeAllListeners()
        tickHandler.removeCallbacks(tickRunnable)
    }

    private fun closeDrawerIfOpen() {
        drawerLayout?.let { d ->
            if (d.isDrawerOpen(GravityCompat.START)) d.closeDrawer(GravityCompat.START)
        }
    }

    private fun mw(top: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(top) }

    private fun makeInput(
        hintText: String,
        top: Int = 10,
        inputKind: Int? = null,
        prefill: String? = null
    ): EditText {
        return EditText(this).apply {
            hint = hintText
            if (inputKind != null) inputType = inputKind
            if (prefill != null) setText(prefill)
            applyDarkStyle()
            layoutParams = mw(top)
        }
    }

    private fun darkDialog(): AlertDialog.Builder =
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)

    private fun tv(value: String, size: Float, colorHex: String, bold: Boolean = false): TextView {
        return TextView(this).apply {
            text = value
            textSize = size
            setTextColor(Color.parseColor(colorHex))
            if (bold) setTypeface(Typeface.DEFAULT_BOLD)
        }
    }

    private fun currentAvatarKey(): String {
        val email = auth.currentUser?.email.orEmpty().trim().lowercase(Locale.getDefault())
        return "avatar_${makeSafeDocId(email.ifBlank { "default" })}"
    }

    private fun saveAvatarFromUri(uri: Uri) {
        try {
            contentResolver.openInputStream(uri)?.use { stream ->
                val raw = BitmapFactory.decodeStream(stream) ?: return
                val scaled = Bitmap.createScaledBitmap(raw, 240, 240, true)
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
                val b64 = Base64.encodeToString(out.toByteArray(), Base64.DEFAULT)
                getSharedPreferences("gruz_prefs", Context.MODE_PRIVATE)
                    .edit().putString(currentAvatarKey(), b64).apply()
                menuAvatarView?.setImageBitmap(scaled)
                showToast("Фото профиля обновлено")
            }
        } catch (_: Exception) {
            showToast("Не удалось загрузить фото")
        }
    }

    private fun loadAvatarBitmap(): Bitmap? {
        return try {
            val b64 = getSharedPreferences("gruz_prefs", Context.MODE_PRIVATE)
                .getString(currentAvatarKey(), null) ?: return null
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Exception) {
            null
        }
    }

    private fun getUserRating(userEmail: String): String {
        val worker = workersMap[userEmail.trim().lowercase(Locale.getDefault())]
        val value = (worker?.rating ?: 4.0).coerceIn(1.0, 5.0)
        return String.format(Locale.getDefault(), "%.1f", value)
    }

    private fun getRatingColor(rating: Double): String {
        return when {
            rating >= 4.5 -> "#10B981"
            rating >= 4.0 -> "#FBBF24"
            else -> "#EF4444"
        }
    }

    private fun changeRating(login: String, delta: Double) {
        val ref = db.collection("workers")
            .document(makeSafeDocId(login.trim().lowercase(Locale.getDefault())))
        db.runTransaction { tx ->
            val snap = tx.get(ref)
            if (snap.exists()) {
                val old = snap.getDouble("rating") ?: 4.0
                tx.update(ref, "rating", (old + delta).coerceIn(1.0, 5.0))
            }
            null
        }.addOnFailureListener { err -> showToast("Рейтинг не изменён: ${err.message}") }
    }

    private fun openSupportTelegram() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(supportTelegramUrl)))
        } catch (_: Exception) {
            showToast("Telegram: $supportTelegramUrl")
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(channelId, "Заявки", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Новые заявки и отклики"
                enableVibration(true)
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun requestPostNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) postNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun fireLocalNotification(title: String, body: String) {
        try {
            val builder = NotificationCompat.Builder(this, channelId)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val id = notifCounter++
            if (notifCounter > 900000) notifCounter = 1000
            nm.notify(id, builder.build())
        } catch (_: Exception) {
        }
    }

    private fun processIncomingOrderAlerts(newOrders: List<MovingOrder>) {
        val me = auth.currentUser?.email.orEmpty().trim()

        if (!initialSnapshotDone) {
            knownOrderIds.clear()
            knownLogCount.clear()
            for (o in newOrders) {
                knownOrderIds.add(o.id)
                knownLogCount[o.id] = o.acceptLogs.size
            }
            initialSnapshotDone = true
            return
        }

        for (o in newOrders) {
            if (!knownOrderIds.contains(o.id)) {
                knownOrderIds.add(o.id)
                knownLogCount[o.id] = o.acceptLogs.size
                if (!o.adminEmail.equals(me, ignoreCase = true)) {
                    val modeText = if (o.orderType == "HOURLY") {
                        "${formatSum(o.workerRatePerHour)}/ч"
                    } else {
                        "ставка ${formatSum(o.workerFixedShare)}"
                    }
                    fireLocalNotification(
                        "Новая заявка ($modeText)",
                        o.title.ifBlank { "Появилась новая заявка" }
                    )
                }
            } else {
                val prev = knownLogCount[o.id] ?: 0
                val curr = o.acceptLogs.size
                knownLogCount[o.id] = curr
                if (curr > prev && o.adminEmail.equals(me, ignoreCase = true)) {
                    val last = o.acceptLogs.lastOrNull().orEmpty()
                    if (!last.startsWith(me, ignoreCase = true)) {
                        fireLocalNotification("Заявку приняли", "$last — ${o.title}")
                    }
                }
            }
        }
    }

    private fun removeAllListeners() {
        ordersSub?.remove()
        workersSub?.remove()
        poolSub?.remove()
        adminsSub?.remove()
        ordersSub = null
        workersSub = null
        poolSub = null
        adminsSub = null
    }

    private fun setupRootContainer() {
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#141A24"), Color.parseColor("#090B0F"))
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }
        setContentView(rootLayout)
    }

    private fun rebuildUi() {
        rootLayout.removeAllViews()
        drawerLayout = null
        removeAllListeners()
        initialSnapshotDone = false
        knownOrderIds.clear()
        knownLogCount.clear()

        val currentUser = auth.currentUser
        if (currentUser == null) {
            isSuperAdmin = false
            isCurrentUserAdmin = false
            activeTab = "ALL"
            showAuthScreen()
        } else {
            val email = currentUser.email.orEmpty().trim()
            isSuperAdmin = evaluateSuperAdmin(email)
            isCurrentUserAdmin = isSuperAdmin || evaluateRegularAdmin(email)
            activeTab = "ALL"
            showMainScreen(email.ifBlank { "user" })
            renderOrdersList()
            listenAdmins(email)
            listenOrders()
            listenWorkers()
            if (isSuperAdmin) listenPoolAccounts()
        }
    }

    private fun evaluateSuperAdmin(email: String): Boolean {
        val clean = email.trim().lowercase(Locale.getDefault())
        if (clean.isEmpty()) return false
        return clean.substringBefore("@") == "bytovskij02"
    }

    private fun evaluateRegularAdmin(email: String): Boolean {
        val clean = email.trim().lowercase(Locale.getDefault())
        if (clean.isEmpty()) return false
        if (clean == "admin2@gruz.local") return true
        if (firestoreAdminsMap[clean] == true) return true
        return firestoreAdminsMap.entries.any { e ->
            e.value && e.key.equals(clean, ignoreCase = true)
        }
    }

    private fun listenAdmins(currentEmail: String) {
        adminsSub = db.collection("admins")
            .addSnapshotListener { snap, _ ->
                val next = mutableMapOf<String, Boolean>()
                for (doc in snap?.documents.orEmpty()) {
                    try {
                        val emailField = doc.getString("email").orEmpty().trim().lowercase(Locale.getDefault())
                        val docKey = doc.id.trim().lowercase(Locale.getDefault())
                        val isActive = doc.getBoolean("active") ?: doc.getBoolean("isAdmin") ?: true
                        if (docKey.isNotEmpty()) next[docKey] = isActive
                        if (emailField.isNotEmpty()) next[emailField] = isActive
                    } catch (_: Exception) {
                    }
                }
                firestoreAdminsMap = next

                val nextSuper = evaluateSuperAdmin(currentEmail)
                val nextAdmin = nextSuper || evaluateRegularAdmin(currentEmail)
                if ((nextSuper != isSuperAdmin || nextAdmin != isCurrentUserAdmin) && auth.currentUser != null) {
                    rebuildUi()
                }
            }
    }

    private fun showAuthScreen() {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
            background = makeCardBg("#1C2026", "#2E3540")
        }

        val heading = tv("gruz-app", 24f, "#FFFFFF", true).apply { gravity = Gravity.CENTER }
        val subHeading = tv("Вход в аккаунт", 14f, "#9AA4B8").apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(18))
        }

        val emailField = makeInput("Логин (email)", 0, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        val passField = makeInput(
            "Пароль", 10,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        )

        val signInBtn = Button(this).apply {
            text = "ВОЙТИ"
            setTextColor(Color.WHITE)
            setTypeface(Typeface.DEFAULT_BOLD)
            background = makeBtnBg("#1E9E4A")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(48)
            ).apply { topMargin = dp(18) }
            setOnClickListener {
                val email = emailField.text.toString().trim()
                val pass = passField.text.toString().trim()
                if (email.isEmpty() || pass.isEmpty()) {
                    showToast("Введите логин и пароль")
                    return@setOnClickListener
                }
                auth.signInWithEmailAndPassword(email, pass)
                    .addOnSuccessListener { rebuildUi() }
                    .addOnFailureListener { err -> showToast("Ошибка входа: ${err.message}") }
            }
        }

        box.addView(heading)
        box.addView(subHeading)
        box.addView(emailField)
        box.addView(passField)
        box.addView(signInBtn)
        wrap.addView(box)
        rootLayout.addView(wrap)
    }

    private fun showMainScreen(userEmail: String) {
        val drawer = DrawerLayout(this).apply {
            setScrimColor(Color.parseColor("#99000000"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }
        drawerLayout = drawer

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = DrawerLayout.LayoutParams(
                DrawerLayout.LayoutParams.MATCH_PARENT,
                DrawerLayout.LayoutParams.MATCH_PARENT
            )
        }

        val headerBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }

        val menuBtn = Button(this).apply {
            text = "≡"
            textSize = 24f
            setTextColor(Color.WHITE)
            background = null
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(40))
            setOnClickListener {
                if (drawer.childCount > 1) drawer.removeViewAt(1)
                drawer.addView(buildLeftDrawerPanel(userEmail))
                drawer.post { drawer.openDrawer(GravityCompat.START) }
            }
        }

        screenTitleView = tv("Все заявки", 20f, "#FFFFFF", true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(16)
            }
        }

        headerBar.addView(menuBtn)
        headerBar.addView(screenTitleView)

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }

        ordersListLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(28))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        scrollView.addView(ordersListLayout)
        content.addView(headerBar)
        content.addView(scrollView)

        drawer.addView(content)
        drawer.addView(buildLeftDrawerPanel(userEmail))
        rootLayout.addView(drawer)
    }

    private fun buildLeftDrawerPanel(userEmail: String): View {
        val roleLabel = when {
            isSuperAdmin -> "Суперадмин"
            isCurrentUserAdmin -> "Администратор"
            else -> "Грузчик"
        }

        val panelWidth = minOf(dp(300), (resources.displayMetrics.widthPixels * 0.84f).toInt())
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0D0F13"))
            layoutParams = DrawerLayout.LayoutParams(
                panelWidth,
                DrawerLayout.LayoutParams.MATCH_PARENT,
                GravityCompat.START
            )
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(40), dp(20), dp(20))
        }

        val profileBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(20))
        }

        val avatar = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(60), dp(60))
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#1C2026"))
            }
            clipToOutline = true
            val bmp = loadAvatarBitmap()
            if (bmp != null) setImageBitmap(bmp) else setImageResource(android.R.drawable.ic_menu_camera)
            setOnClickListener { pickAvatarLauncher.launch("image/*") }
        }
        menuAvatarView = avatar

        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        info.addView(tv(userEmail.substringBefore("@"), 18f, "#FFFFFF", true))
        info.addView(tv(roleLabel, 13f, "#8E939C"))
        
        val ratingStr = getUserRating(userEmail)
        val ratingVal = ratingStr.toDoubleOrNull() ?: 4.0
        info.addView(tv("★ $ratingStr", 14f, getRatingColor(ratingVal), true).apply {
            setPadding(0, dp(4), 0, 0)
        })

        profileBox.addView(avatar)
        profileBox.addView(info)
        box.addView(profileBox)

        box.addView(View(this).apply {
            setBackgroundColor(Color.parseColor("#1C2026"))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply { bottomMargin = dp(16) }
        })

        fun menuItem(iconResId: Int, label: String, textColor: String = "#E2E8F0", action: () -> Unit) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(16), dp(8), dp(16))
                isClickable = true
                setOnClickListener {
                    closeDrawerIfOpen()
                    action()
                }
            }

            val img = ImageView(this).apply {
                setImageResource(iconResId)
                setColorFilter(Color.parseColor(textColor))
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
            }

            val textView = tv(label, 16f, textColor).apply {
                setPadding(dp(16), 0, 0, 0)
            }

            item.addView(img)
            item.addView(textView)
            box.addView(item)
        }

        fun goTab(tab: String, title: String) {
            activeTab = tab
            screenTitleView.text = title
            renderOrdersList()
        }

        menuItem(android.R.drawable.ic_menu_sort_by_size, "Все заявки") { goTab("ALL", "Все заявки") }
        menuItem(android.R.drawable.ic_menu_agenda, "Мои заявки (В работе)") { goTab("MY_ACTIVE", "Мои заявки (В работе)") }
        
        menuItem(android.R.drawable.ic_menu_recent_history, "История (Заработок)") { goTab("HISTORY", "История заработка") }

        if (isCurrentUserAdmin) {
            box.addView(tv("ДЛЯ АДМИНОВ", 11f, "#5C6370", true).apply {
                setPadding(dp(8), dp(20), 0, dp(8))
            })
            menuItem(android.R.drawable.ic_input_add, "+ Создать заявку", "#FFFFFF") { openCreateOrderModal() }
            menuItem(android.R.drawable.ic_menu_manage, "Мои заказы (админ)") { goTab("MY_ADMIN", "Мои заказы (админ)") }
        }

        if (isSuperAdmin) {
            menuItem(android.R.drawable.ic_menu_add, "Добавить пользователя") { openAssignFreeAccountModal() }
            menuItem(android.R.drawable.ic_menu_myplaces, "Пользователи (ТПА / Метро)") { openWorkersModal() }
        }

        box.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, dp(20))
        })

        menuItem(android.R.drawable.ic_menu_help, "Помощь (@yuzikn)") { openSupportTelegram() }
        menuItem(android.R.drawable.ic_lock_power_off, "Выйти", "#E53935") {
            auth.signOut()
            rebuildUi()
        }

        scroll.addView(box)
        return scroll
    }

    private fun listenPoolAccounts() {
        if (!isSuperAdmin) return
        poolSub = db.collection("account_pool")
            .addSnapshotListener { snap, _ ->
                val list = snap?.documents.orEmpty().mapNotNull { doc ->
                    try {
                        val loginVal = (doc.getString("login") ?: doc.getString("email") ?: doc.id).trim()
                        if (loginVal.isEmpty()) return@mapNotNull null
                        PoolAccount(
                            docId = doc.id,
                            login = loginVal,
                            password = doc.getString("password").orEmpty().trim(),
                            isTaken = doc.getBoolean("isTaken") ?: false
                        )
                    } catch (_: Exception) {
                        null
                    }
                }.sortedBy { acc -> acc.login.lowercase(Locale.getDefault()) }
                poolAccounts = list
            }
    }

    private fun listenWorkers() {
        workersSub = db.collection("workers")
            .addSnapshotListener { snap, err ->
                if (err != null) return@addSnapshotListener
                val currentEmail = auth.currentUser?.email.orEmpty().trim()
                val next = mutableMapOf<String, WorkerContact>()
                for (doc in snap?.documents.orEmpty()) {
                    try {
                        val rawLogin = (doc.getString("login") ?: doc.id).trim()
                        val key = rawLogin.lowercase(Locale.getDefault())
                        if (key.isNotEmpty()) {
                            val isSelf = rawLogin.equals(currentEmail, ignoreCase = true)
                            val canSee = isCurrentUserAdmin || isSelf
                            next[key] = WorkerContact(
                                login = rawLogin,
                                tpaLabel = if (canSee) doc.getString("tpaLabel").orEmpty().trim() else "",
                                telegram = if (canSee) doc.getString("telegram").orEmpty().trim() else "",
                                phone = if (canSee) doc.getString("phone").orEmpty().trim() else "",
                                metro = if (canSee) doc.getString("metro").orEmpty().trim() else "",
                                rating = doc.getDouble("rating") ?: 4.0,
                                isActive = doc.getBoolean("isActive") ?: true
                            )
                        }
                    } catch (_: Exception) {
                    }
                }
                workersMap = next
                renderOrdersList()
            }
    }

    private fun openAssignFreeAccountModal() {
        if (!isSuperAdmin) {
            showToast("Только для суперадмина")
            return
        }
        val freeAccounts = poolAccounts.filter { acc -> !acc.isTaken }
        if (freeAccounts.isEmpty()) {
            darkDialog()
                .setTitle("Нет свободных логинов")
                .setMessage("В коллекции account_pool сейчас нет свободных логинов (isTaken = false). Добавь заготовки логинов и паролей в Firestore или освободи занятый логин.")
                .setPositiveButton("ОК", null)
                .show()
            return
        }

        val scroll = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#181C24")) }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
        }

        val selectLabel = tv("Выбери свободный логин из базы:", 14f, "#FFFFFF", true).apply {
            setPadding(0, 0, 0, dp(6))
        }

        val labels = freeAccounts.map { acc ->
            if (acc.password.isBlank()) acc.login else "${acc.login} (пароль: ${acc.password})"
        }
        val accountSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, labels)
            setBackgroundColor(Color.parseColor("#262C38"))
        }

        val tpaInput = makeInput("ТПА (например, 30 ТПА, необязательно)")
        val tgInput = makeInput("Telegram (ссылка https://t.me/... или @username)")
        val phoneInput = makeInput("Номер телефона", 10, InputType.TYPE_CLASS_PHONE)
        val metroInput = makeInput("Ближайшая станция метро")

        form.addView(selectLabel)
        form.addView(accountSpinner)
        form.addView(tpaInput)
        form.addView(tgInput)
        form.addView(phoneInput)
        form.addView(metroInput)
        scroll.addView(form)

        darkDialog()
            .setTitle("Добавить пользователя")
            .setView(scroll)
            .setPositiveButton("Сохранить") { _, _ ->
                val idx = accountSpinner.selectedItemPosition
                if (idx < 0 || idx >= freeAccounts.size) return@setPositiveButton

                val chosen = freeAccounts[idx]
                val tpaVal = tpaInput.text.toString().trim()
                val tgVal = tgInput.text.toString().trim()
                val phoneVal = phoneInput.text.toString().trim()
                val metroVal = metroInput.text.toString().trim()

                val workerDocId = makeSafeDocId(chosen.login.lowercase(Locale.getDefault()))
                val payload = hashMapOf<String, Any>(
                    "login" to chosen.login,
                    "tpaLabel" to tpaVal,
                    "telegram" to tgVal,
                    "phone" to phoneVal,
                    "metro" to metroVal,
                    "rating" to 4.0,
                    "isActive" to true
                )

                db.collection("workers").document(workerDocId)
                    .set(payload)
                    .addOnSuccessListener {
                        db.collection("account_pool").document(chosen.docId).update("isTaken", true)

                        val passInfo = chosen.password.ifBlank { "из базы Firestore" }
                        darkDialog()
                            .setTitle("Данные для входа готовы")
                            .setMessage(
                                "Логин: ${chosen.login}\n" +
                                    "Пароль: $passInfo\n" +
                                    "Telegram: ${tgVal.ifBlank { "—" }}\n" +
                                    "Телефон: ${phoneVal.ifBlank { "—" }}\n" +
                                    "Метро: ${metroVal.ifBlank { "—" }}"
                            )
                            .setPositiveButton("ОК", null)
                            .show()
                    }
                    .addOnFailureListener { err -> showToast("Ошибка: ${err.message}") }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun openWorkersModal() {
        if (!isSuperAdmin) {
            showToast("Только для суперадмина")
            return
        }
        val scroll = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#181C24")) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(18))
        }

        box.addView(Button(this).apply {
            text = "+ Добавить пользователя из базы"
            setTextColor(Color.WHITE)
            setTypeface(Typeface.DEFAULT_BOLD)
            background = makeBtnBg("#2563EB")
            setOnClickListener { openAssignFreeAccountModal() }
        })

        val sorted = workersMap.values.sortedBy { w -> w.login.lowercase(Locale.getDefault()) }
        if (sorted.isEmpty()) {
            box.addView(tv("Пока нет добавленных пользователей.", 14f, "#A0A8B8").apply {
                setPadding(0, dp(12), 0, 0)
            })
        } else {
            for (w in sorted) {
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = makeCardBg("#12151C", "#2B3240")
                    layoutParams = mw(10)
                    setOnClickListener { openWorkerEditModal(w) }
                }
                val statusStr = if (w.isActive) "" else " [УВОЛЕН]"
                val tpaPart = if (w.tpaLabel.isBlank()) "" else " (${w.tpaLabel})"
                card.addView(
                    tv(
                        "Логин: ${w.login}$tpaPart$statusStr  •  ★ ${String.format(Locale.getDefault(), "%.1f", w.rating)}",
                        14f, if (w.isActive) "#FFFFFF" else "#94A3B8", true
                    )
                )
                card.addView(
                    tv(
                        "Telegram: ${w.telegram.ifBlank { "—" }}\nТел: ${w.phone.ifBlank { "—" }}\nМетро: ${w.metro.ifBlank { "—" }}",
                        13f, "#CBD5E1"
                    ).apply { setPadding(0, dp(4), 0, 0) }
                )
                box.addView(card)
            }
        }

        scroll.addView(box)
        darkDialog()
            .setTitle("Список пользователей")
            .setView(scroll)
            .setPositiveButton("Закрыть", null)
            .show()
    }

    private fun openWorkerEditModal(existing: WorkerContact) {
        if (!isSuperAdmin) {
            showToast("Только для суперадмина")
            return
        }
        val scroll = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#181C24")) }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
        }

        val loginInfo = tv("Логин: ${existing.login}", 15f, "#FFFFFF", true).apply {
            setPadding(0, 0, 0, dp(8))
        }
        val tpaInput = makeInput("ТПА (необязательно)", 0, null, existing.tpaLabel)
        val tgInput = makeInput("Telegram (ссылка или @username)", 10, null, existing.telegram)
        val phoneInput = makeInput("Номер телефона", 10, InputType.TYPE_CLASS_PHONE, existing.phone)
        val metroInput = makeInput("Ближайшая станция метро", 10, null, existing.metro)
        val ratingInput = makeInput(
            "Рейтинг (1.0 - 5.0)", 10,
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL,
            String.format(Locale.US, "%.1f", existing.rating)
        )

        form.addView(loginInfo)
        form.addView(tpaInput)
        form.addView(tgInput)
        form.addView(phoneInput)
        form.addView(metroInput)
        form.addView(ratingInput)
        scroll.addView(form)

        darkDialog()
            .setTitle("Изменить данные пользователя")
            .setView(scroll)
            .setPositiveButton("Сохранить") { _, _ ->
                val docId = makeSafeDocId(existing.login.lowercase(Locale.getDefault()))
                val nextRating = (ratingInput.text.toString().trim().replace(',', '.').toDoubleOrNull()
                    ?: existing.rating).coerceIn(1.0, 5.0)
                val payload = hashMapOf<String, Any>(
                    "login" to existing.login,
                    "tpaLabel" to tpaInput.text.toString().trim(),
                    "telegram" to tgInput.text.toString().trim(),
                    "phone" to phoneInput.text.toString().trim(),
                    "metro" to metroInput.text.toString().trim(),
                    "rating" to nextRating,
                    "isActive" to existing.isActive
                )
                db.collection("workers").document(docId)
                    .set(payload)
                    .addOnSuccessListener { showToast("Данные обновлены") }
                    .addOnFailureListener { err -> showToast("Ошибка: ${err.message}") }
            }
            .setNeutralButton(if (existing.isActive) "Уволить (деактивировать)" else "Восстановить") { _, _ ->
                val docId = makeSafeDocId(existing.login.lowercase(Locale.getDefault()))
                db.collection("workers").document(docId)
                    .update("isActive", !existing.isActive)
                    .addOnSuccessListener { 
                        showToast(if (existing.isActive) "Сотрудник уволен" else "Сотрудник восстановлен") 
                    }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun makeSafeDocId(raw: String): String {
        return raw.replace("/", "_").replace(".", "_dot_").replace("@", "_at_")
    }

    private fun formatWorkerSummary(userLogin: String): String {
        if (!isCurrentUserAdmin) return userLogin
        val c = workersMap[userLogin.trim().lowercase(Locale.getDefault())]
        val statusStr = if (c?.isActive == false) " [УВОЛЕН]" else ""
        val tpaStr = if (c?.tpaLabel.isNullOrBlank()) userLogin else "${c?.tpaLabel} ($userLogin)"
        return "$tpaStr$statusStr\n  Ссылка: ${c?.telegram.orEmpty().ifBlank { "—" }}" +
            "\n  Тел: ${c?.phone.orEmpty().ifBlank { "—" }}" +
            "\n  Метро: ${c?.metro.orEmpty().ifBlank { "—" }}"
    }

    private fun openCreateOrderModal() {
        if (!isCurrentUserAdmin) {
            showToast("Создавать заявки может только админ")
            return
        }

        val scroll = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#181C24")) }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }

        val titleInput = makeInput("Описание заказа (адрес, этажи, вес...)", 0)
        val timeInput = makeInput("Время начала (например, 13:00)", 10, InputType.TYPE_CLASS_TEXT)
        val modeLabel = tv("Режим оплаты:", 14f, "#B8C0D0").apply { setPadding(0, dp(10), 0, dp(4)) }
        val modeSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("Почасовка", "Ставка")
            )
            setBackgroundColor(Color.parseColor("#262C38"))
        }
        val countInput = makeInput("Нужно человек N (например, 2, 3, 5...)", 10, InputType.TYPE_CLASS_NUMBER, "3")

        val hourlyBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = mw(10)
        }
        val clientRateInput = makeInput("Ставка клиента за час", 0, InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val workerRateInput = makeInput("Ставка грузчика за час", 10, InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        hourlyBox.addView(clientRateInput)
        hourlyBox.addView(workerRateInput)

        val fixedBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = mw(10)
        }
        val fixedCashInput = makeInput("Касса за заказ (Общая сумма)", 0, InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val workerFixedShareInput = makeInput("Сколько получит грузчик (ЗП)", 10, InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        fixedBox.addView(fixedCashInput)
        fixedBox.addView(workerFixedShareInput)

        val cardInput = makeInput("Карта для этого заказа", 10, InputType.TYPE_CLASS_TEXT)

        modeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                val isHourly = pos == 0
                hourlyBox.visibility = if (isHourly) View.VISIBLE else View.GONE
                fixedBox.visibility = if (isHourly) View.GONE else View.VISIBLE
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        form.addView(titleInput)
        form.addView(timeInput)
        form.addView(modeLabel)
        form.addView(modeSpinner)
        form.addView(countInput)
        form.addView(hourlyBox)
        form.addView(fixedBox)
        form.addView(cardInput)
        scroll.addView(form)

        darkDialog()
            .setTitle("Новая заявка")
            .setView(scroll)
            .setPositiveButton("Создать") { _, _ ->
                val titleVal = titleInput.text.toString().trim()
                if (titleVal.isEmpty()) {
                    showToast("Напиши описание заявки")
                    return@setPositiveButton
                }

                val isHourly = modeSpinner.selectedItemPosition == 0
                val workers = countInput.text.toString().trim().toIntOrNull()?.coerceAtLeast(1) ?: 1

                val docData = hashMapOf<String, Any>(
                    "title" to titleVal,
                    "plannedStartTime" to timeInput.text.toString().trim(),
                    "orderType" to if (isHourly) "HOURLY" else "FIXED",
                    "status" to "NEW",
                    "workersCount" to workers,
                    "cardNumber" to cardInput.text.toString().trim(),
                    "adminEmail" to auth.currentUser?.email.orEmpty(),
                    "acceptedUsers" to emptyList<String>(),
                    "acceptLogs" to emptyList<String>(),
                    "createdAt" to System.currentTimeMillis()
                )

                if (isHourly) {
                    docData["clientRatePerHour"] = clientRateInput.text.toString().trim().replace(',', '.').toDoubleOrNull() ?: 0.0
                    docData["workerRatePerHour"] = workerRateInput.text.toString().trim().replace(',', '.').toDoubleOrNull() ?: 0.0
                    docData["fixedCash"] = 0.0
                    docData["workerFixedShare"] = 0.0
                } else {
                    docData["fixedCash"] = fixedCashInput.text.toString().trim().replace(',', '.').toDoubleOrNull() ?: 0.0
                    docData["workerFixedShare"] = workerFixedShareInput.text.toString().trim().replace(',', '.').toDoubleOrNull() ?: 0.0
                    docData["clientRatePerHour"] = 0.0
                    docData["workerRatePerHour"] = 0.0
                }

                db.collection("orders")
                    .add(docData)
                    .addOnSuccessListener { showToast("Заявка создана") }
                    .addOnFailureListener { err -> showToast("Ошибка: ${err.message}") }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun listenOrders() {
        ordersSub = db.collection("orders")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    renderOrdersList()
                    return@addSnapshotListener
                }
                val parsed = snap?.documents.orEmpty().mapNotNull { doc ->
                    try {
                        val rawUsers = doc.get("acceptedUsers") as? List<*>
                        val usersList = rawUsers?.mapNotNull { item -> item?.toString() } ?: emptyList()
                        val rawLogs = doc.get("acceptLogs") as? List<*>
                        val logsList = rawLogs?.mapNotNull { item -> item?.toString() } ?: emptyList()

                        MovingOrder(
                            id = doc.id,
                            title = doc.getString("title").orEmpty(),
                            orderType = doc.getString("orderType") ?: "HOURLY",
                            status = doc.getString("status") ?: "NEW",
                            workersCount = (doc.getLong("workersCount") ?: 2L).toInt().coerceAtLeast(1),
                            clientRatePerHour = doc.getDouble("clientRatePerHour") ?: 0.0,
                            workerRatePerHour = doc.getDouble("workerRatePerHour") ?: 0.0,
                            fixedCash = doc.getDouble("fixedCash") ?: 0.0,
                            workerFixedShare = doc.getDouble("workerFixedShare") ?: 0.0,
                            cardNumber = doc.getString("cardNumber").orEmpty(),
                            adminEmail = doc.getString("adminEmail").orEmpty(),
                            acceptedUsers = usersList,
                            acceptLogs = logsList,
                            createdAt = doc.getLong("createdAt") ?: 0L,
                            plannedStartTime = doc.getString("plannedStartTime").orEmpty(),
                            startedAt = doc.getLong("startedAt"),
                            finishedAt = doc.getLong("finishedAt"),
                            lockedHours = doc.getDouble("lockedHours")
                        )
                    } catch (_: Exception) {
                        null
                    }
                }
                ordersCache = parsed
                processIncomingOrderAlerts(parsed)
                renderOrdersList()
            }
    }

    private fun acceptOrderSlot(order: MovingOrder) {
        val me = auth.currentUser?.email.orEmpty()
        if (me.isBlank()) {
            showToast("Нет активного аккаунта")
            return
        }

        val ref = db.collection("orders").document(order.id)
        db.runTransaction { tx ->
            val snap = tx.get(ref)
            val currentStatus = snap.getString("status") ?: "NEW"
            val maxWorkers = (snap.getLong("workersCount") ?: order.workersCount.toLong()).toInt().coerceAtLeast(1)

            val currentUsers = (snap.get("acceptedUsers") as? List<*>)
                ?.mapNotNull { item -> item?.toString() }
                ?.toMutableList() ?: mutableListOf()
            val currentLogs = (snap.get("acceptLogs") as? List<*>)
                ?.mapNotNull { item -> item?.toString() }
                ?.toMutableList() ?: mutableListOf()

            if (currentStatus == "DONE") throw IllegalStateException("Заказ уже выполнен")
            if (currentUsers.contains(me)) throw IllegalStateException("Ты уже принял этот заказ")
            if (currentUsers.size >= maxWorkers) throw IllegalStateException("Набор закрыт ($maxWorkers/$maxWorkers)")

            currentUsers.add(me)
            val stamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
            currentLogs.add("$me [$stamp]")

            val nextStatus = if (currentUsers.size >= maxWorkers) "IN_PROGRESS" else currentStatus
            tx.update(
                ref,
                mapOf(
                    "acceptedUsers" to currentUsers,
                    "acceptLogs" to currentLogs,
                    "status" to nextStatus
                )
            )
            null
        }.addOnSuccessListener {
            showToast("Заказ принят")
        }.addOnFailureListener { err ->
            showToast(err.message ?: "Не удалось принять заказ")
        }
    }

    private fun computeBillableHours(elapsedMs: Long): Double {
        if (elapsedMs <= 0L) return 2.0
        val mins = ceil(elapsedMs / 60_000.0)
        val halfHours = ceil(mins / 30.0)
        return maxOf(2.0, halfHours * 0.5)
    }

    private fun formatClock(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val hrs = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return String.format(Locale.getDefault(), "%02d:%02d:%02d", hrs, mins, secs)
    }

    private fun formatSum(amount: Double): String {
        val nearInt = amount.roundToLong()
        return if (abs(amount - nearInt) < 0.001) nearInt.toString()
        else String.format(Locale.getDefault(), "%.1f", amount)
    }

    private fun formatHourVal(hrs: Double): String {
        val whole = hrs.toInt()
        return if (abs(hrs - whole) < 0.001) whole.toString()
        else String.format(Locale.getDefault(), "%.1f", hrs)
    }

    private fun formatDateShort(ms: Long): String {
        return SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(ms))
    }

    private fun showResult(order: MovingOrder, hours: Double) {
        val summary = if (order.orderType == "HOURLY") {
            val totalClient = hours * order.clientRatePerHour * order.workersCount
            val workerShare = hours * order.workerRatePerHour
            "Часов к расчёту: ${formatHourVal(hours)}\n" +
                "Забрать с клиента: ${formatSum(totalClient)}\n" +
                "Твоя доля: ${formatSum(workerShare)}"
        } else {
            "Забрать с клиента: ${formatSum(order.fixedCash)}\n" +
                "Твоя доля: ${formatSum(order.workerFixedShare)}"
        }
        val cardLine = "Карта: ${order.cardNumber.ifBlank { "не указана" }}"

        darkDialog()
            .setTitle("Заказ выполнен")
            .setMessage("$summary\n$cardLine")
            .setPositiveButton("ОК", null)
            .show()
    }

    private fun renderOrdersList() {
        if (!::ordersListLayout.isInitialized) return
        ordersListLayout.removeAllViews()

        val me = auth.currentUser?.email.orEmpty()
        var filtered = when (activeTab) {
            "MY_ADMIN" -> if (isCurrentUserAdmin) {
                ordersCache.filter { o -> o.adminEmail.equals(me, ignoreCase = true) }
            } else ordersCache
            "MY_ACTIVE" -> ordersCache.filter { o ->
                o.status != "DONE" && o.acceptedUsers.any { it.equals(me, ignoreCase = true) }
            }
            "HISTORY" -> ordersCache.filter { o ->
                o.status == "DONE" && o.acceptedUsers.any { it.equals(me, ignoreCase = true) }
            }
            else -> ordersCache
        }

        if (activeTab == "HISTORY") {
            var totalEarned = 0.0
            for (o in filtered) {
                if (o.orderType == "HOURLY") {
                    val hours = o.lockedHours ?: 0.0
                    totalEarned += hours * o.workerRatePerHour
                } else {
                    totalEarned += o.workerFixedShare
                }
            }
            val totalTv = tv("💰 Заработано за всё время: ${formatSum(totalEarned)}", 18f, "#10B981", true).apply {
                setPadding(dp(16), dp(16), dp(16), dp(16))
                background = makeCardBg("#10131A", "#2E394B")
                gravity = Gravity.CENTER
            }
            ordersListLayout.addView(totalTv)
            
            if (filtered.isEmpty()) {
                ordersListLayout.addView(tv("Выполненных заказов пока нет", 15f, "#9BA3B4").apply {
                    setPadding(dp(16), dp(16), dp(16), dp(16))
                })
                return
            }
        } else {
            if (filtered.isEmpty()) {
                ordersListLayout.addView(tv("Заявок пока нет", 15f, "#9BA3B4").apply {
                    setPadding(dp(16), dp(16), dp(16), dp(16))
                    background = makeCardBg("#14171D", "#252B38")
                })
                return
            }
        }

        val nowMs = System.currentTimeMillis()
        for (order in filtered) {
            val showContacts = isCurrentUserAdmin && activeTab == "MY_ADMIN"
            ordersListLayout.addView(buildCardView(order, nowMs, showContacts))
        }
    }

    private fun buildCardView(order: MovingOrder, nowMs: Long, showContactsInCard: Boolean): View {
        val me = auth.currentUser?.email.orEmpty()
        val hasAccepted = order.acceptedUsers.any { it.equals(me, ignoreCase = true) }
        val canSeeFullDetails = isCurrentUserAdmin || hasAccepted

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = makeCardBg("#14171D", "#252B38")
            layoutParams = mw().apply { bottomMargin = dp(16) }
        }

        val statusText = when (order.status) {
            "IN_PROGRESS" -> "В работе"
            "DONE" -> "Выполнена"
            else -> "Новая"
        }
        val statusBg = when (order.status) {
            "IN_PROGRESS" -> "#F59E0B"
            "DONE" -> "#10B981"
            else -> "#60A5FA"
        }
        
        val badge = TextView(this).apply {
            text = statusText
            textSize = 11f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor(statusBg + "33"))
            }
        }

        val modeName = if (order.orderType == "HOURLY") "Почасовка" else "Ставка"
        val topLine = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topLine.addView(badge)
        topLine.addView(tv("  $modeName, мест: ${order.acceptedUsers.size}/${order.workersCount}", 12f, statusBg, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        topLine.addView(
            tv(if (order.createdAt > 0L) formatDateShort(order.createdAt) else "", 12f, "#8D96A8")
        )

        card.addView(topLine)
        card.addView(tv(order.title, 18f, "#FFFFFF", true).apply { setPadding(0, dp(10), 0, dp(6)) })

        if (order.adminEmail.isNotBlank()) {
            card.addView(tv("Админ: ${order.adminEmail}", 13f, "#94A3B8").apply {
                setPadding(0, 0, 0, dp(6))
            })
        }
        
        if (order.plannedStartTime.isNotBlank()) {
             card.addView(tv("⏰ Начало: ${order.plannedStartTime}", 14f, "#FBBF24", true).apply {
                setPadding(0, 0, 0, dp(8))
            })
        }

        val logList = if (order.acceptLogs.isNotEmpty()) order.acceptLogs else order.acceptedUsers
        if (logList.isNotEmpty()) {
            card.addView(
                tv(
                    "Приняли (${order.acceptedUsers.size}/${order.workersCount}): ${logList.joinToString(", ")}",
                    13f, "#F59E0B"
                ).apply { setPadding(0, 0, 0, dp(8)) }
            )
        }

        if (showContactsInCard && order.acceptedUsers.isNotEmpty()) {
            val contactsBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = makeCardBg("#10131A", "#2E394B")
                layoutParams = mw().apply { bottomMargin = dp(12) }
            }
            contactsBox.addView(
                tv("Приняли заказ (ТПА, ссылка, тел, метро):", 13f, "#93C5FD", true).apply {
                    setPadding(0, 0, 0, dp(8))
                }
            )

            for (loginItem in order.acceptedUsers) {
                val info = workersMap[loginItem.trim().lowercase(Locale.getDefault())]
                val tpaHeader = if (info?.tpaLabel.isNullOrBlank()) loginItem else "${info?.tpaLabel} ($loginItem)"
                val phoneStr = info?.phone.orEmpty()

                val itemBlock = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, dp(8), 0, dp(8))
                }
                val rateVal = info?.rating ?: 4.0
                itemBlock.addView(tv("• $tpaHeader  ★ ${String.format(Locale.getDefault(), "%.1f", rateVal)}", 14f, getRatingColor(rateVal), true))
                itemBlock.addView(
                    tv("   Ссылка: ${info?.telegram.orEmpty().ifBlank { "—" }}", 13f, "#CBD5E1")
                )
                itemBlock.addView(
                    tv(
                        if (phoneStr.isBlank()) "   Тел: —" else "   Тел: $phoneStr (нажми для звонка)",
                        13f, if (phoneStr.isBlank()) "#94A3B8" else "#34D399"
                    ).apply {
                        if (phoneStr.isNotBlank()) {
                            setOnClickListener {
                                startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phoneStr")))
                            }
                        }
                    }
                )
                itemBlock.addView(
                    tv("   Метро: ${info?.metro.orEmpty().ifBlank { "—" }}", 13f, "#FBBF24")
                )
                
                if (info?.isActive == false) {
                     itemBlock.addView(tv("   [УВОЛЕН]", 12f, "#EF4444", true))
                }

                itemBlock.addView(Button(this).apply {
                    text = "Опоздал (−0.3)"
                    textSize = 12f
                    setTextColor(Color.WHITE)
                    background = makeBtnBg("#5C1D24")
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)
                    ).apply { topMargin = dp(8) }
                    setOnClickListener {
                        darkDialog()
                            .setMessage("Понизить рейтинг $loginItem за опоздание?")
                            .setPositiveButton("Да") { _, _ -> changeRating(loginItem, -0.3) }
                            .setNegativeButton("Нет", null)
                            .show()
                    }
                })
                contactsBox.addView(itemBlock)
            }
            card.addView(contactsBox)
        }

        val calcBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = makeCardBg("#0F1218", "#202633")
            layoutParams = mw(8).apply { bottomMargin = dp(12) }
        }

        val calcTv = tv("", 14f, "#E5E9F0").apply { setLineSpacing(dp(4).toFloat(), 1f) }

        if (!canSeeFullDetails) {
            calcTv.text = if (order.orderType == "FIXED") {
                "Режим: Ставка • Детали откроются после принятия заказа"
            } else {
                "Ставка грузчика: ${formatSum(order.workerRatePerHour)}/ч • Детали откроются после принятия заказа"
            }
            calcBox.addView(calcTv)
        } else {
            if (order.orderType == "FIXED") {
                calcTv.text = "С клиента (касса): ${formatSum(order.fixedCash)}" +
                              "\nЗабрать грузчикам (ЗП): ${formatSum(order.workerFixedShare)}"
            } else {
                val startVal = order.startedAt
                val elapsed = when {
                    startVal == null -> 0L
                    order.status == "DONE" && order.finishedAt != null -> (order.finishedAt - startVal).coerceAtLeast(0L)
                    order.status == "IN_PROGRESS" -> (nowMs - startVal).coerceAtLeast(0L)
                    else -> 0L
                }
                val hoursVal = order.lockedHours ?: if (startVal != null) computeBillableHours(elapsed) else 2.0
                val clientSum = hoursVal * order.clientRatePerHour * order.workersCount
                val workerSum = hoursVal * order.workerRatePerHour * order.workersCount
                val perPerson = if (order.workersCount > 0) workerSum / order.workersCount else workerSum

                val timerStatus = when {
                    startVal == null -> "Таймер: ждёт СТАРТ (мин. 2 ч)"
                    order.status == "IN_PROGRESS" -> "Таймер: ${formatClock(elapsed)}  |  К расчёту: ${formatHourVal(hoursVal)} ч"
                    else -> "Отработано: ${formatClock(elapsed)}  |  К расчёту: ${formatHourVal(hoursVal)} ч"
                }

                calcTv.text = timerStatus +
                    "\nС клиента (${formatSum(order.clientRatePerHour)}/ч × ${order.workersCount}): ${formatSum(clientSum)}" +
                    "\nЗабрать грузчикам (${formatSum(order.workerRatePerHour)}/ч): ${formatSum(workerSum)} (по ${formatSum(perPerson)} на чел.)"
            }
            calcBox.addView(calcTv)
            calcBox.addView(
                tv("Карта: ${order.cardNumber.ifBlank { "не указана" }}", 13f, "#93C5FD", true).apply {
                    setPadding(0, dp(8), 0, 0)
                }
            )
        }

        card.addView(calcBox)
        card.addView(buildCardActions(order))
        return card
    }

    private fun buildCardActions(order: MovingOrder): View {
        val me = auth.currentUser?.email.orEmpty()
        val alreadyJoined = order.acceptedUsers.any { it.equals(me, ignoreCase = true) }
        val hasFreePlaces = order.acceptedUsers.size < order.workersCount

        val wrapper = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val topActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        if (order.status != "DONE") {
            if (!alreadyJoined && hasFreePlaces) {
                topActions.addView(Button(this).apply {
                    text = "ПРИНЯТЬ (${order.acceptedUsers.size}/${order.workersCount})"
                    setTextColor(Color.WHITE)
                    setTypeface(Typeface.DEFAULT_BOLD)
                    background = makeBtnBg("#2563EB")
                    layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) }
                    setOnClickListener { acceptOrderSlot(order) }
                })
            } else if (!hasFreePlaces && !alreadyJoined) {
                topActions.addView(
                    tv("Набор закрыт (${order.acceptedUsers.size}/${order.workersCount})", 13f, "#9BA3B4", true).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) }
                    }
                )
            }

            if (alreadyJoined || isCurrentUserAdmin) {
                val startedMs = order.startedAt
                topActions.addView(Button(this).apply {
                    text = if (startedMs == null) "СТАРТ" else "ЗАВЕРШИТЬ"
                    setTextColor(Color.WHITE)
                    setTypeface(Typeface.DEFAULT_BOLD)
                    background = makeBtnBg(if (startedMs == null) "#D97706" else "#1D4ED8")
                    layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
                    setOnClickListener {
                        var isLate = false
                        if (startedMs == null && order.plannedStartTime.isNotBlank()) {
                            try {
                                val timeParts = order.plannedStartTime.split(":")
                                if (timeParts.size == 2) {
                                    val calendar = Calendar.getInstance()
                                    calendar.set(Calendar.HOUR_OF_DAY, timeParts[0].toInt())
                                    calendar.set(Calendar.MINUTE, timeParts[1].toInt())
                                    calendar.set(Calendar.SECOND, 0)
                                    val tenMinutes = 10 * 60 * 1000L
                                    if (System.currentTimeMillis() > calendar.timeInMillis + tenMinutes) {
                                        isLate = true
                                    }
                                }
                            } catch (_: Exception) {}
                        }

                        if (isLate && startedMs == null) {
                            darkDialog()
                                .setTitle("Опоздание!")
                                .setMessage("Вы не нажали СТАРТ вовремя (по графику ${order.plannedStartTime}).\nВаш рейтинг снижен на 0.5.")
                                .setPositiveButton("Понятно") { _, _ ->
                                    changeRating(me, -0.5)
                                    val ref = db.collection("orders").document(order.id)
                                    ref.update(
                                        mapOf(
                                            "status" to "IN_PROGRESS",
                                            "startedAt" to System.currentTimeMillis()
                                        )
                                    ).addOnFailureListener { err -> showToast("Ошибка старта: ${err.message}") }
                                }
                                .setCancelable(false)
                                .show()
                        } else {
                            val ref = db.collection("orders").document(order.id)
                            if (startedMs == null) {
                                ref.update(
                                    mapOf(
                                        "status" to "IN_PROGRESS",
                                        "startedAt" to System.currentTimeMillis()
                                    )
                                ).addOnFailureListener { err -> showToast("Ошибка старта: ${err.message}") }
                            } else {
                                darkDialog()
                                    .setTitle("Завершение заказа")
                                    .setMessage("Завершить заказ?")
                                    .setPositiveButton("Да") { _, _ ->
                                        val endMs = System.currentTimeMillis()
                                        val elapsed = (endMs - startedMs).coerceAtLeast(0L)
                                        val finalHrs = if (order.orderType == "HOURLY") computeBillableHours(elapsed) else 0.0

                                        val patch = mutableMapOf<String, Any>(
                                            "status" to "DONE",
                                            "finishedAt" to endMs
                                        )
                                        if (order.orderType == "HOURLY") patch["lockedHours"] = finalHrs

                                        ref.update(patch)
                                            .addOnSuccessListener {
                                                order.acceptedUsers.forEach { changeRating(it, 0.1) }
                                                showResult(order, finalHrs)
                                            }
                                            .addOnFailureListener { err ->
                                                showToast("Ошибка завершения: ${err.message}")
                                            }
                                    }
                                    .setNegativeButton("Нет", null)
                                    .show()
                            }
                        }
                    }
                })
            }
        }

        val bottomActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = mw(8)
        }

        bottomActions.addView(Button(this).apply {
            text = "РАСЧЁТ / ЛОГИ"
            setTextColor(Color.WHITE)
            setTypeface(Typeface.DEFAULT_BOLD)
            background = makeBtnBg("#0F766E")
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) }
            setOnClickListener { openDetailsDialog(order, System.currentTimeMillis()) }
        })

        if (isSuperAdmin) {
            bottomActions.addView(Button(this).apply {
                text = "УДАЛИТЬ"
                setTextColor(Color.WHITE)
                setTypeface(Typeface.DEFAULT_BOLD)
                background = makeBtnBg("#5C1D24")
                layoutParams = LinearLayout.LayoutParams(dp(96), dp(42))
                setOnClickListener {
                    darkDialog()
                        .setTitle("Удалить заявку?")
                        .setMessage("Заявка «${order.title}» будет удалена.")
                        .setPositiveButton("Удалить") { _, _ ->
                            db.collection("orders").document(order.id)
                                .delete()
                                .addOnSuccessListener { showToast("Заявка удалена") }
                                .addOnFailureListener { err -> showToast("Ошибка удаления: ${err.message}") }
                        }
                        .setNegativeButton("Отмена", null)
                        .show()
                }
            })
        }

        if (topActions.childCount > 0) wrapper.addView(topActions)
        wrapper.addView(bottomActions)
        return wrapper
    }

    private fun openDetailsDialog(order: MovingOrder, nowMs: Long) {
        val me = auth.currentUser?.email.orEmpty()
        val hasAccepted = order.acceptedUsers.any { it.equals(me, ignoreCase = true) }
        val canSeeFullDetails = isCurrentUserAdmin || hasAccepted

        val peopleBlock = if (order.acceptedUsers.isNotEmpty()) {
            order.acceptedUsers.joinToString("\n\n") { u ->
                if (isCurrentUserAdmin) "• ${formatWorkerSummary(u)}" else "• $u"
            }
        } else if (order.acceptLogs.isNotEmpty()) {
            order.acceptLogs.joinToString("\n") { "• $it" }
        } else {
            "• Пока никто не принял"
        }

        val cardText = if (canSeeFullDetails) order.cardNumber.ifBlank { "не указана" } else "скрыто до принятия"
        val adminText = order.adminEmail.ifBlank { "не указан" }

        val body = if (!canSeeFullDetails) {
            "Админ: $adminText\n" +
                "Режим: ${if (order.orderType == "FIXED") "Ставка" else "Почасовка"}\n" +
                "Мест: ${order.acceptedUsers.size}/${order.workersCount}\n" +
                "Полный расчёт и карта откроются после нажатия ПРИНЯТЬ.\n\n" +
                "Приняли:\n$peopleBlock"
        } else if (order.orderType == "FIXED") {
            "Админ: $adminText\nРежим: Ставка\n" +
                "Мест: ${order.acceptedUsers.size}/${order.workersCount}\n" +
                "С клиента (касса): ${formatSum(order.fixedCash)}\n" +
                "На ЗП грузчику: ${formatSum(order.workerFixedShare)}\n\n" +
                "Приняли:\n$peopleBlock\n\nКарта: $cardText"
        } else {
            val startVal = order.startedAt
            val elapsed = when {
                startVal == null -> 0L
                order.status == "DONE" && order.finishedAt != null -> (order.finishedAt - startVal).coerceAtLeast(0L)
                order.status == "IN_PROGRESS" -> (nowMs - startVal).coerceAtLeast(0L)
                else -> 0L
            }
            val hoursVal = order.lockedHours ?: if (startVal != null) computeBillableHours(elapsed) else 2.0
            val clientSum = hoursVal * order.clientRatePerHour * order.workersCount
            val workerSum = hoursVal * order.workerRatePerHour * order.workersCount
            val perWorker = if (order.workersCount > 0) workerSum / order.workersCount else workerSum
            val factTimeText = if (startVal != null) formatClock(elapsed) else "00:00:00"

            "Админ: $adminText\nРежим: Почасовка\nФакт время: $factTimeText\n" +
                "К расчёту: ${formatHourVal(hoursVal)} ч (мин. 2 ч, шаг 0.5 ч)\n" +
                "Мест: ${order.acceptedUsers.size}/${order.workersCount}\n\n" +
                "С клиента (${formatSum(order.clientRatePerHour)}/ч): ${formatSum(clientSum)}\n" +
                "Забрать грузчикам (${formatSum(order.workerRatePerHour)}/ч): ${formatSum(workerSum)}\n" +
                "На каждого грузчика: ${formatSum(perWorker)}\n\n" +
                "Приняли:\n$peopleBlock\n\nКарта: $cardText"
        }

        darkDialog()
            .setTitle("Детали и логи")
            .setMessage(body)
            .setPositiveButton("ОК", null)
            .show()
    }

    private fun EditText.applyDarkStyle() {
        setTextColor(Color.WHITE)
        setHintTextColor(Color.parseColor("#8892A6"))
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = makeCardBg("#1C2026", "#2E3540")
    }

    private fun makeBtnBg(hex: String): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(10).toFloat()
            setColor(Color.parseColor(hex))
        }
    }

    private fun makeCardBg(fillHex: String, borderHex: String): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(12).toFloat()
            setColor(Color.parseColor(fillHex))
            setStroke(dp(1), Color.parseColor(borderHex))
        }
    }

    private fun dp(px: Int): Int = (px * resources.displayMetrics.density).toInt()

    private fun showToast(text: String): String {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
        return text
    }
}
