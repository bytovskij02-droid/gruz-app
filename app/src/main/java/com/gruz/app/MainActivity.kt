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
import android.media.AudioAttributes
import android.media.RingtoneManager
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
import android.widget.Switch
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
    val passwordHint: String = "",
    val rating: Double = 5.0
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
    val cardNumber: String = "",
    val adminEmail: String = "",
    val acceptedUsers: List<String> = emptyList(),
    val acceptLogs: List<String> = emptyList(),
    val createdAt: Long = 0L,
    val startedAt: Long? = null,
    val finishedAt: Long? = null,
    val lockedHours: Double? = null
)

class MainActivity : AppCompatActivity() {

    private val supportTelegramUrl = "https://t.me/yuzikn"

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
    private var soundEnabled: Boolean = true

    private var ordersInitialSnapshotDone: Boolean = false
    private var knownOrderIds: MutableSet<String> = mutableSetOf()
    private var knownLogCountByOrder: MutableMap<String, Int> = mutableMapOf()
    private var notifCounter: Int = 1000

    private val ordersChannelId = "gruz_orders_channel"
    private val updatesChannelId = "gruz_updates_channel"

    private val postNotifPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                showToast("Уведомления отключены — включи в настройках")
            }
        }

    private val pickAvatarLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri != null) {
                saveAvatarFromUri(uri)
            }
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

        val prefs = getSharedPreferences("gruz_prefs", Context.MODE_PRIVATE)
        soundEnabled = prefs.getBoolean("sound_enabled", true)

        createNotificationChannels()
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
        drawerLayout?.let { drawer ->
            if (drawer.isDrawerOpen(GravityCompat.START)) {
                drawer.closeDrawer(GravityCompat.START)
            }
        }
    }

    // ---------------- АВАТАРКА И РЕЙТИНГ ----------------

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

    private fun currentAvatarKey(): String {
        val email = auth.currentUser?.email.orEmpty().trim().lowercase(Locale.getDefault())
        return "avatar_${makeSafeDocId(email.ifBlank { "default" })}"
    }

    private fun saveAvatarFromUri(uri: Uri) {
        try {
            contentResolver.openInputStream(uri)?.use { stream ->
                val rawBitmap = BitmapFactory.decodeStream(stream) ?: return
                val scaled = Bitmap.createScaledBitmap(rawBitmap, 240, 240, true)
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
                val b64 = Base64.encodeToString(out.toByteArray(), Base64.DEFAULT)

                getSharedPreferences("gruz_prefs", Context.MODE_PRIVATE)
                    .edit()
                    .putString(currentAvatarKey(), b64)
                    .apply()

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
        val ratingVal = worker?.rating ?: 5.0
        return String.format(Locale.getDefault(), "%.1f", ratingVal.coerceIn(1.0, 5.0))
    }

    private fun openSupportTelegram() {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(supportTelegramUrl))
            startActivity(intent)
        } catch (_: Exception) {
            showToast("Telegram: $supportTelegramUrl")
        }
    }

    // ---------------- ЗВУКИ И УВЕДОМЛЕНИЯ ----------------

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val orderSoundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val msgSoundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

            val audioAttrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            val ordersChannel = NotificationChannel(
                ordersChannelId,
                "Новые заявки",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Звук и уведомление при появлении новой заявки"
                enableVibration(true)
                setSound(orderSoundUri, audioAttrs)
            }

            val updatesChannel = NotificationChannel(
                updatesChannelId,
                "Отклики и сообщения",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Звук и уведомление при принятии заказа и событиях"
                enableVibration(true)
                setSound(msgSoundUri, audioAttrs)
            }

            nm.createNotificationChannel(ordersChannel)
            nm.createNotificationChannel(updatesChannel)
        }
    }

    private fun requestPostNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                postNotifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun fireLocalNotification(channelId: String, title: String, body: String) {
        try {
            val builder = NotificationCompat.Builder(this, channelId)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setSilent(!soundEnabled)

            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val id = notifCounter++
            if (notifCounter > 900000) notifCounter = 1000
            nm.notify(id, builder.build())
        } catch (_: Exception) {
        }
    }

    private fun processIncomingOrderAlerts(newOrders: List<MovingOrder>) {
        val me = auth.currentUser?.email.orEmpty().trim()

        if (!ordersInitialSnapshotDone) {
            knownOrderIds.clear()
            knownLogCountByOrder.clear()
            for (o in newOrders) {
                knownOrderIds.add(o.id)
                knownLogCountByOrder[o.id] = o.acceptLogs.size
            }
            ordersInitialSnapshotDone = true
            return
        }

        for (o in newOrders) {
            if (!knownOrderIds.contains(o.id)) {
                knownOrderIds.add(o.id)
                knownLogCountByOrder[o.id] = o.acceptLogs.size
                if (!o.adminEmail.equals(me, ignoreCase = true)) {
                    val modeText = if (o.orderType == "HOURLY") {
                        "${formatSum(o.workerRatePerHour)}/ч"
                    } else {
                        "ставка ${formatSum(o.fixedCash)}"
                    }
                    fireLocalNotification(
                        channelId = ordersChannelId,
                        title = "Новая заявка ($modeText)",
                        body = o.title.ifBlank { "Появилась новая заявка в ленте" }
                    )
                }
            } else {
                val prevLogs = knownLogCountByOrder[o.id] ?: 0
                val currLogs = o.acceptLogs.size
                if (currLogs > prevLogs) {
                    knownLogCountByOrder[o.id] = currLogs
                    val lastLog = o.acceptLogs.lastOrNull().orEmpty()
                    if (!lastLog.startsWith(me, ignoreCase = true)) {
                        fireLocalNotification(
                            channelId = updatesChannelId,
                            title = "Отклик по заказу",
                            body = "$lastLog — ${o.title}"
                        )
                    }
                } else {
                    knownLogCountByOrder[o.id] = currLogs
                }
            }
        }
    }

    // ---------------- ОСНОВА И СЛУШАТЕЛИ ----------------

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
            setBackgroundColor(Color.parseColor("#0D0F13"))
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
        ordersInitialSnapshotDone = false
        knownOrderIds.clear()
        knownLogCountByOrder.clear()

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
            if (isSuperAdmin) {
                listenPoolAccounts()
            }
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
        return firestoreAdminsMap.entries.any { entry ->
            entry.value && entry.key.equals(clean, ignoreCase = true)
        }
    }

    private fun listenAdmins(currentEmail: String) {
        adminsSub = db.collection("admins")
            .addSnapshotListener { snap, _ ->
                val nextAdmins = mutableMapOf<String, Boolean>()
                for (doc in snap?.documents.orEmpty()) {
                    try {
                        val emailField = doc.getString("email").orEmpty().trim().lowercase(Locale.getDefault())
                        val docKey = doc.id.trim().lowercase(Locale.getDefault())
                        val isActive = doc.getBoolean("active")
                            ?: doc.getBoolean("isAdmin")
                            ?: true
                        if (docKey.isNotEmpty()) {
                            nextAdmins[docKey] = isActive
                        }
                        if (emailField.isNotEmpty()) {
                            nextAdmins[emailField] = isActive
                        }
                    } catch (_: Exception) {
                    }
                }
                firestoreAdminsMap = nextAdmins

                val nextSuper = evaluateSuperAdmin(currentEmail)
                val nextAdmin = nextSuper || evaluateRegularAdmin(currentEmail)
                if (nextSuper != isSuperAdmin || nextAdmin != isCurrentUserAdmin) {
                    isSuperAdmin = nextSuper
                    isCurrentUserAdmin = nextAdmin
                    if (!isCurrentUserAdmin && activeTab == "MY_ADMIN") {
                        activeTab = "ALL"
                        if (::screenTitleView.isInitialized) {
                            screenTitleView.text = "Лента заявок"
                        }
                    }
                    if (isSuperAdmin && poolSub == null) {
                        listenPoolAccounts()
                    } else if (!isSuperAdmin) {
                        poolSub?.remove()
                        poolSub = null
                        poolAccounts = emptyList()
                    }
                    workersSub?.remove()
                    listenWorkers()
                    if (auth.currentUser != null) {
                        rebuildUi()
                    }
                }
            }
    }

    // ---------------- ВХОД ----------------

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
            background = makeCardBg("#14171D", "#252B38")
        }

        val heading = TextView(this).apply {
            text = "gruz-app"
            textSize = 24f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }

        val subHeading = TextView(this).apply {
            text = "Вход в аккаунт"
            textSize = 14f
            setTextColor(Color.parseColor("#9AA4B8"))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(18))
        }

        val emailField = EditText(this).apply {
            hint = "Логин (email)"
            inputType = InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            applyDarkStyle()
        }

        val passField = EditText(this).apply {
            hint = "Пароль"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            applyDarkStyle()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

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

    // ---------------- ГЛАВНЫЙ ЭКРАН И ЛЕВЫЙ ВЫЕЗДНОЙ DRAWER ----------------

    private fun showMainScreen(userEmail: String) {
        val drawer = DrawerLayout(this).apply {
            setScrimColor(Color.parseColor("#99000000"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }
        drawerLayout = drawer

        val contentColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0D0F13"))
            layoutParams = DrawerLayout.LayoutParams(
                DrawerLayout.LayoutParams.MATCH_PARENT,
                DrawerLayout.LayoutParams.MATCH_PARENT
            )
        }

        val headerBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(16), dp(12))
            setBackgroundColor(Color.parseColor("#11141A"))
        }

        val leftDotsBtn = Button(this).apply {
            text = "⋮"
            textSize = 20f
            setTextColor(Color.WHITE)
            background = makeBtnBg("#1D222C")
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(40))
            setOnClickListener { drawer.openDrawer(GravityCompat.START) }
        }

        screenTitleView = TextView(this).apply {
            text = when (activeTab) {
                "MY_ADMIN" -> "Мои заказы (админ)"
                "MY_ACTIVE" -> "Мои в работе"
                else -> "Лента заявок"
            }
            textSize = 18f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
            }
        }

        headerBar.addView(leftDotsBtn)
        headerBar.addView(screenTitleView)

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }

        ordersListLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(28))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        scrollView.addView(ordersListLayout)
        contentColumn.addView(headerBar)
        contentColumn.addView(scrollView)

        val drawerPanel = buildLeftDrawerPanel(userEmail)
        drawer.addView(contentColumn)
        drawer.addView(drawerPanel)
        rootLayout.addView(drawer)
    }

    private fun buildLeftDrawerPanel(userEmail: String): View {
        val roleLabel = when {
            isSuperAdmin -> "Суперадмин"
            isCurrentUserAdmin -> "Администратор"
            else -> "Работник"
        }
        val ratingStr = getUserRating(userEmail)
        val totalOrders = ordersCache.size
        val activeCount = ordersCache.count { order -> order.status == "IN_PROGRESS" }
        val myCount = if (isCurrentUserAdmin) {
            ordersCache.count { order -> order.adminEmail.equals(userEmail, ignoreCase = true) }
        } else {
            ordersCache.count { order -> order.acceptedUsers.any { it.equals(userEmail, ignoreCase = true) } }
        }

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#11141B"))
            layoutParams = DrawerLayout.LayoutParams(
                dp(300).coerceAtMost((resources.displayMetrics.widthPixels * 0.84f).toInt()),
                DrawerLayout.LayoutParams.MATCH_PARENT,
                GravityCompat.START
            )
        }

        val menuBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(20))
            setBackgroundColor(Color.parseColor("#11141B"))
        }

        val profileCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = makeCardBg("#161A23", "#272E3D")
        }

        val topProfileRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val avatarColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val avatarIv = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(64))
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = makeCardBg("#202633", "#3A4354")
            val bmp = loadAvatarBitmap()
            if (bmp != null) {
                setImageBitmap(bmp)
            } else {
                setImageResource(android.R.drawable.ic_menu_camera)
            }
            setOnClickListener { pickAvatarLauncher.launch("image/*") }
        }
        menuAvatarView = avatarIv

        val ratingTv = TextView(this).apply {
            text = "★ $ratingStr"
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#FBBF24"))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        }

        avatarColumn.addView(avatarIv)
        avatarColumn.addView(ratingTv)

        val infoColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
            }
        }

        val loginTv = TextView(this).apply {
            text = userEmail
            textSize = 14f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
        }

        val roleTv = TextView(this).apply {
            text = roleLabel
            textSize = 12f
            setTextColor(Color.parseColor("#9AA4B8"))
            setPadding(0, dp(2), 0, dp(6))
        }

        val uploadPhotoBtn = Button(this).apply {
            text = "Загрузить фото"
            textSize = 12f
            setTextColor(Color.WHITE)
            background = makeBtnBg("#232936")
            setPadding(dp(10), 0, dp(10), 0)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34))
            setOnClickListener { pickAvatarLauncher.launch("image/*") }
        }

        infoColumn.addView(loginTv)
        infoColumn.addView(roleTv)
        infoColumn.addView(uploadPhotoBtn)

        topProfileRow.addView(avatarColumn)
        topProfileRow.addView(infoColumn)

        val statsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }

        fun makeStatCell(value: String, label: String, marginEndDp: Int): LinearLayout {
            return LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(8), dp(6), dp(8))
                background = makeCardBg("#101318", "#222733")
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(marginEndDp)
                }
                addView(TextView(this@MainActivity).apply {
                    text = value
                    textSize = 16f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                })
                addView(TextView(this@MainActivity).apply {
                    text = label
                    textSize = 11f
                    setTextColor(Color.parseColor("#8D96A8"))
                    gravity = Gravity.CENTER
                })
            }
        }

        statsRow.addView(makeStatCell(totalOrders.toString(), "Заявки", 6))
        statsRow.addView(makeStatCell(activeCount.toString(), "В работе", 6))
        statsRow.addView(makeStatCell(myCount.toString(), if (isCurrentUserAdmin) "Мои (адм)" else "Мои", 0))

        val soundRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }

        val soundLabel = TextView(this).apply {
            text = "Звук уведомлений"
            textSize = 13f
            setTextColor(Color.parseColor("#E2E8F0"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val soundSwitch = Switch(this).apply {
            isChecked = soundEnabled
            setOnCheckedChangeListener { _, checked ->
                soundEnabled = checked
                getSharedPreferences("gruz_prefs", Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean("sound_enabled", checked)
                    .apply()
                showToast(if (checked) "Звук включён" else "Звук выключен")
            }
        }

        soundRow.addView(soundLabel)
        soundRow.addView(soundSwitch)

        profileCard.addView(topProfileRow)
        profileCard.addView(statsRow)
        profileCard.addView(soundRow)

        fun makeNavBtn(text: String, bgHex: String, topMarginDp: Int = 8): Button {
            return Button(this).apply {
                this.text = text
                setTextColor(Color.WHITE)
                textSize = 14f
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setPadding(dp(14), 0, dp(14), 0)
                background = makeBtnBg(bgHex)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(44)
                ).apply { topMargin = dp(topMarginDp) }
            }
        }

        val allFeedBtn = makeNavBtn("Лента заявок", "#1A1F29", 14)
        val myActiveBtn = makeNavBtn("Мои в работе", "#1A1F29", 8)

        val adminSectionLabel = TextView(this).apply {
            text = if (isSuperAdmin) "ПАНЕЛЬ УПРАВЛЕНИЯ" else "ПАНЕЛЬ АДМИНА"
            textSize = 11f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#93C5FD"))
            setPadding(dp(4), dp(14), 0, dp(2))
            visibility = if (isCurrentUserAdmin) View.VISIBLE else View.GONE
        }

        val createBtn = makeNavBtn("+ Создать заявку", "#2563EB", 6).apply {
            visibility = if (isCurrentUserAdmin) View.VISIBLE else View.GONE
        }
        val myAdminBtn = makeNavBtn("Мои заказы (админ)", "#1E3A8A", 8).apply {
            visibility = if (isCurrentUserAdmin) View.VISIBLE else View.GONE
        }
        val addUserBtn = makeNavBtn("Добавить пользователя", "#0F766E", 8).apply {
            visibility = if (isSuperAdmin) View.VISIBLE else View.GONE
        }
        val workersListBtn = makeNavBtn("Пользователи (ТПА / Метро)", "#1A1F29", 8).apply {
            visibility = if (isSuperAdmin) View.VISIBLE else View.GONE
        }

        val helpBtn = makeNavBtn("Помощь (@yuzikn)", "#1D2432", 14)
        val logoutBtn = makeNavBtn("Выйти", "#7F1D1D", 10)

        allFeedBtn.setOnClickListener {
            activeTab = "ALL"
            screenTitleView.text = "Лента заявок"
            renderOrdersList()
            closeDrawerIfOpen()
        }

        myActiveBtn.setOnClickListener {
            activeTab = "MY_ACTIVE"
            screenTitleView.text = "Мои в работе"
            renderOrdersList()
            closeDrawerIfOpen()
        }

        createBtn.setOnClickListener {
            closeDrawerIfOpen()
            if (!isCurrentUserAdmin) {
                showToast("Только для админа")
                return@setOnClickListener
            }
            openCreateOrderModal()
        }

        myAdminBtn.setOnClickListener {
            if (!isCurrentUserAdmin) {
                showToast("Недостаточно прав")
                return@setOnClickListener
            }
            activeTab = "MY_ADMIN"
            screenTitleView.text = "Мои заказы (админ)"
            renderOrdersList()
            closeDrawerIfOpen()
        }

        addUserBtn.setOnClickListener {
            closeDrawerIfOpen()
            if (!isSuperAdmin) {
                showToast("Только для суперадмина")
                return@setOnClickListener
            }
            openAssignFreeAccountModal()
        }

        workersListBtn.setOnClickListener {
            closeDrawerIfOpen()
            if (!isSuperAdmin) {
                showToast("Только для суперадмина")
                return@setOnClickListener
            }
            openWorkersModal()
        }

        helpBtn.setOnClickListener {
            closeDrawerIfOpen()
            openSupportTelegram()
        }

        logoutBtn.setOnClickListener {
            closeDrawerIfOpen()
            auth.signOut()
            rebuildUi()
        }

        menuBox.addView(profileCard)
        menuBox.addView(allFeedBtn)
        menuBox.addView(myActiveBtn)
        menuBox.addView(adminSectionLabel)
        menuBox.addView(createBtn)
        menuBox.addView(myAdminBtn)
        menuBox.addView(addUserBtn)
        menuBox.addView(workersListBtn)
        menuBox.addView(helpBtn)
        menuBox.addView(logoutBtn)
        scroll.addView(menuBox)
        return scroll
    }

    // ---------------- ПУЛ ЛОГИНОВ ИЗ FIRESTORE И ДОБАВЛЕНИЕ ПОЛЬЗОВАТЕЛЯ ----------------

    private fun listenPoolAccounts() {
        if (!isSuperAdmin) return
        poolSub = db.collection("account_pool")
            .addSnapshotListener { snap, _ ->
                val list = snap?.documents.orEmpty().mapNotNull { doc ->
                    try {
                        val loginVal = (doc.getString("login") ?: doc.getString("email") ?: doc.id).trim()
                        if (loginVal.isEmpty()) return@mapNotNull null
                        val takenVal = doc.getBoolean("isTaken") ?: false
                        PoolAccount(
                            docId = doc.id,
                            login = loginVal,
                            password = if (isSuperAdmin) doc.getString("password").orEmpty().trim() else "",
                            isTaken = takenVal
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
                if (err != null) {
                    return@addSnapshotListener
                }
                val currentEmail = auth.currentUser?.email.orEmpty().trim()
                val nextMap = mutableMapOf<String, WorkerContact>()
                for (doc in snap?.documents.orEmpty()) {
                    try {
                        val rawLogin = (doc.getString("login") ?: doc.id).trim()
                        val key = rawLogin.lowercase(Locale.getDefault())
                        if (key.isNotEmpty()) {
                            val isSelf = rawLogin.equals(currentEmail, ignoreCase = true)
                            val canSeeContacts = isSuperAdmin || isCurrentUserAdmin || isSelf
                            nextMap[key] = WorkerContact(
                                login = rawLogin,
                                tpaLabel = if (canSeeContacts) doc.getString("tpaLabel").orEmpty().trim() else "",
                                telegram = if (canSeeContacts) doc.getString("telegram").orEmpty().trim() else "",
                                phone = if (canSeeContacts) doc.getString("phone").orEmpty().trim() else "",
                                metro = if (canSeeContacts) doc.getString("metro").orEmpty().trim() else "",
                                passwordHint = "",
                                rating = doc.getDouble("rating") ?: 5.0
                            )
                        }
                    } catch (_: Exception) {
                    }
                }
                workersMap = nextMap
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
            AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Нет свободных логинов")
                .setMessage("В коллекции account_pool сейчас нет свободных логинов (isTaken = false). Добавь заготовки логинов и паролей в Firestore или освободи занятый логин.")
                .setPositiveButton("ОК", null)
                .show()
            return
        }

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#181C24"))
        }

        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
        }

        val selectLabel = TextView(this).apply {
            text = "Выбери свободный логин из базы:"
            setTextColor(Color.parseColor("#93C5FD"))
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(0, 0, 0, dp(6))
        }

        val labels = freeAccounts.map { acc ->
            if (acc.password.isBlank()) acc.login else "${acc.login} (пароль: ${acc.password})"
        }

        val accountSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, labels)
            setBackgroundColor(Color.parseColor("#262C38"))
        }

        val tpaInput = EditText(this).apply {
            hint = "ТПА (например, 30 ТПА, необязательно)"
            applyDarkStyle()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        val tgInput = EditText(this).apply {
            hint = "Telegram (ссылка https://t.me/... или @username)"
            applyDarkStyle()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        val phoneInput = EditText(this).apply {
            hint = "Номер телефона"
            inputType = InputType.TYPE_CLASS_PHONE
            applyDarkStyle()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        val metroInput = EditText(this).apply {
            hint = "Ближайшая станция метро"
            applyDarkStyle()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        form.addView(selectLabel)
        form.addView(accountSpinner)
        form.addView(tpaInput)
        form.addView(tgInput)
        form.addView(phoneInput)
        form.addView(metroInput)
        scroll.addView(form)

        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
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
                val workerPayload = hashMapOf<String, Any>(
                    "login" to chosen.login,
                    "tpaLabel" to tpaVal,
                    "telegram" to tgVal,
                    "phone" to phoneVal,
                    "metro" to metroVal,
                    "rating" to 4.0
                )

                db.collection("workers").document(workerDocId)
                    .set(workerPayload)
                    .addOnSuccessListener {
                        db.collection("account_pool").document(chosen.docId)
                            .update("isTaken", true)

                        val passInfo = chosen.password.ifBlank { "из базы Firestore" }
                        val tgText = tgVal.ifBlank { "—" }
                        val phoneText = phoneVal.ifBlank { "—" }
                        val metroText = metroVal.ifBlank { "—" }

                        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                            .setTitle("Данные для входа готовы")
                            .setMessage(
                                """
                                Логин: ${chosen.login}
                                Пароль: $passInfo
                                Telegram: $tgText
                                Телефон: $phoneText
                                Метро: $metroText
                                """.trimIndent()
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
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#181C24"))
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(18))
        }

        val addBtn = Button(this).apply {
            text = "+ Добавить пользователя из базы"
            setTextColor(Color.WHITE)
            setTypeface(Typeface.DEFAULT_BOLD)
            background = makeBtnBg("#2563EB")
            setOnClickListener { openAssignFreeAccountModal() }
        }
        box.addView(addBtn)

        val sorted = workersMap.values.sortedBy { w -> w.login.lowercase(Locale.getDefault()) }
        if (sorted.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = "Пока нет добавленных пользователей. Нажми кнопку выше, чтобы выбрать логин и вбить ТГ, телефон и метро."
                setTextColor(Color.parseColor("#A0A8B8"))
                setPadding(0, dp(12), 0, 0)
            }
            box.addView(emptyTv)
        } else {
            for (w in sorted) {
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = makeCardBg("#12151C", "#2B3240")
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(10) }
                    setOnClickListener { openWorkerEditModal(w) }
                }

                val tpaPart = if (w.tpaLabel.isBlank()) "" else " (${w.tpaLabel})"
                val tv1 = TextView(this).apply {
                    text = "Логин: ${w.login}$tpaPart  •  ★ ${String.format(Locale.getDefault(), "%.1f", w.rating)}"
                    setTextColor(Color.WHITE)
                    setTypeface(Typeface.DEFAULT_BOLD)
                    textSize = 14f
                }

                val tv2 = TextView(this).apply {
                    val tgDisplay = w.telegram.ifBlank { "—" }
                    val phoneDisplay = w.phone.ifBlank { "—" }
                    val metroDisplay = w.metro.ifBlank { "—" }
                    text = buildString {
                        appendLine("Telegram: $tgDisplay")
                        appendLine("Тел: $phoneDisplay")
                        append("Метро: $metroDisplay")
                    }
                    setTextColor(Color.parseColor("#CBD5E1"))
                    textSize = 13f
                    setPadding(0, dp(4), 0, 0)
                }

                card.addView(tv1)
                card.addView(tv2)
                box.addView(card)
            }
        }

        scroll.addView(box)

        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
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
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#181C24"))
        }

        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
        }

        val loginInfo = TextView(this).apply {
            text = "Логин: ${existing.login}"
            setTextColor(Color.WHITE)
            setTypeface(Typeface.DEFAULT_BOLD)
            textSize = 15f
            setPadding(0, 0, 0, dp(8))
        }

        val tpaInput = EditText(this).apply {
            hint = "ТПА (необязательно)"
            setText(existing.tpaLabel)
            applyDarkStyle()
        }

        val tgInput = EditText(this).apply {
            hint = "Telegram (ссылка или @username)"
            setText(existing.telegram)
            applyDarkStyle()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        val phoneInput = EditText(this).apply {
            hint = "Номер телефона"
            setText(existing.phone)
            inputType = InputType.TYPE_CLASS_PHONE
            applyDarkStyle()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        val metroInput = EditText(this).apply {
            hint = "Ближайшая станция метро"
            setText(existing.metro)
            applyDarkStyle()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        val ratingInput = EditText(this).apply {
            hint = "Рейтинг (1.0 - 5.0)"
            setText(String.format(Locale.getDefault(), "%.1f", existing.rating))
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            applyDarkStyle()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        form.addView(loginInfo)
        form.addView(tpaInput)
        form.addView(tgInput)
        form.addView(phoneInput)
        form.addView(metroInput)
        form.addView(ratingInput)
        scroll.addView(form)

        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Изменить данные пользователя")
            .setView(scroll)
            .setPositiveButton("Сохранить") { _, _ ->
                val docId = makeSafeDocId(existing.login.lowercase(Locale.getDefault()))
                val nextRating = (ratingInput.text.toString().trim().replace(',', '.').toDoubleOrNull() ?: existing.rating)
                    .coerceIn(1.0, 5.0)
                val payload = hashMapOf<String, Any>(
                    "login" to existing.login,
                    "tpaLabel" to tpaInput.text.toString().trim(),
                    "telegram" to tgInput.text.toString().trim(),
                    "phone" to phoneInput.text.toString().trim(),
                    "metro" to metroInput.text.toString().trim(),
                    "rating" to nextRating
                )
                db.collection("workers").document(docId)
                    .set(payload)
                    .addOnSuccessListener { showToast("Данные обновлены") }
                    .addOnFailureListener { err -> showToast("Ошибка: ${err.message}") }
            }
            .setNeutralButton("Освободить логин") { _, _ ->
                val docId = makeSafeDocId(existing.login.lowercase(Locale.getDefault()))
                db.collection("workers").document(docId).delete()
                val matchingPool = poolAccounts.find { acc -> acc.login.equals(existing.login, ignoreCase = true) }
                if (matchingPool != null) {
                    db.collection("account_pool").document(matchingPool.docId)
                        .update("isTaken", false)
                }
                showToast("Логин освобождён")
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun makeSafeDocId(raw: String): String {
        return raw.replace("/", "_").replace(".", "_dot_").replace("@", "_at_")
    }

    private fun formatWorkerSummary(userLogin: String): String {
        if (!isCurrentUserAdmin) return userLogin
        val contact = workersMap[userLogin.trim().lowercase(Locale.getDefault())]
        val tpaStr = if (contact?.tpaLabel.isNullOrBlank()) userLogin else "${contact?.tpaLabel} ($userLogin)"
        val linkStr = contact?.telegram.orEmpty().ifBlank { "—" }
        val phoneStr = contact?.phone.orEmpty().ifBlank { "—" }
        val metroStr = contact?.metro.orEmpty().ifBlank { "—" }
        return "$tpaStr\n  Ссылка: $linkStr\n  Тел: $phoneStr\n  Метро: $metroStr"
    }

    // ---------------- СОЗДАНИЕ ЗАЯВКИ ----------------

    private fun openCreateOrderModal() {
        if (!isCurrentUserAdmin) {
            showToast("Создавать заявки может только админ")
            return
        }

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#181C24"))
        }

        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }

        val titleInput = EditText(this).apply {
            hint = "Описание заказа (адрес, этажи, вес...)"
            applyDarkStyle()
        }

        val modeLabel = TextView(this).apply {
            text = "Режим оплаты:"
            setTextColor(Color.parseColor("#B8C0D0"))
            setPadding(0, dp(10), 0, dp(4))
        }

        val modes = listOf("Почасовка", "Ставка")
        val modeSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, modes)
            setBackgroundColor(Color.parseColor("#262C38"))
        }

        val countInput = EditText(this).apply {
            hint = "Нужно человек N (например, 2, 3, 5...)"
            setText("3")
            inputType = InputType.TYPE_CLASS_NUMBER
            applyDarkStyle()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        val hourlyBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        val clientRateInput = EditText(this).apply {
            hint = "Ставка клиента за час"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            applyDarkStyle()
        }

        val workerRateInput = EditText(this).apply {
            hint = "Ставка грузчика за час"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            applyDarkStyle()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        hourlyBox.addView(clientRateInput)
        hourlyBox.addView(workerRateInput)

        val fixedCashInput = EditText(this).apply {
            hint = "Касса за заказ"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            applyDarkStyle()
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        val cardInput = EditText(this).apply {
            hint = "Карта для этого заказа"
            inputType = InputType.TYPE_CLASS_TEXT
            applyDarkStyle()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        modeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                val isHourly = pos == 0
                hourlyBox.visibility = if (isHourly) View.VISIBLE else View.GONE
                fixedCashInput.visibility = if (isHourly) View.GONE else View.VISIBLE
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        form.addView(titleInput)
        form.addView(modeLabel)
        form.addView(modeSpinner)
        form.addView(countInput)
        form.addView(hourlyBox)
        form.addView(fixedCashInput)
        form.addView(cardInput)
        scroll.addView(form)

        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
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
                val cardVal = cardInput.text.toString().trim()
                val adminVal = auth.currentUser?.email.orEmpty()

                val docData = hashMapOf<String, Any>(
                    "title" to titleVal,
                    "orderType" to if (isHourly) "HOURLY" else "FIXED",
                    "status" to "NEW",
                    "workersCount" to workers,
                    "cardNumber" to cardVal,
                    "adminEmail" to adminVal,
                    "acceptedUsers" to emptyList<String>(),
                    "acceptLogs" to emptyList<String>(),
                    "createdAt" to System.currentTimeMillis()
                )

                if (isHourly) {
                    val cRate = clientRateInput.text.toString().trim().replace(',', '.').toDoubleOrNull() ?: 0.0
                    val wRate = workerRateInput.text.toString().trim().replace(',', '.').toDoubleOrNull() ?: 0.0
                    docData["clientRatePerHour"] = cRate
                    docData["workerRatePerHour"] = wRate
                    docData["fixedCash"] = 0.0
                } else {
                    val cashVal = fixedCashInput.text.toString().trim().replace(',', '.').toDoubleOrNull() ?: 0.0
                    docData["fixedCash"] = cashVal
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

    // ---------------- FIRESTORE И РАСЧЁТЫ ----------------

    @Suppress("UNCHECKED_CAST")
    private fun listenOrders() {
        ordersSub = db.collection("orders")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    renderOrdersList()
                    return@addSnapshotListener
                }
                val docs = snap?.documents.orEmpty()
                val parsed = docs.mapNotNull { doc ->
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
                            cardNumber = doc.getString("cardNumber").orEmpty(),
                            adminEmail = doc.getString("adminEmail").orEmpty(),
                            acceptedUsers = usersList,
                            acceptLogs = logsList,
                            createdAt = doc.getLong("createdAt") ?: 0L,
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

            @Suppress("UNCHECKED_CAST")
            val currentUsers = (snap.get("acceptedUsers") as? List<*>)
                ?.mapNotNull { item -> item?.toString() }
                ?.toMutableList() ?: mutableListOf()

            @Suppress("UNCHECKED_CAST")
            val currentLogs = (snap.get("acceptLogs") as? List<*>)
                ?.mapNotNull { item -> item?.toString() }
                ?.toMutableList() ?: mutableListOf()

            if (currentStatus == "DONE") {
                throw IllegalStateException("Заказ уже выполнен")
            }
            if (currentUsers.contains(me)) {
                throw IllegalStateException("Ты уже принял этот заказ")
            }
            if (currentUsers.size >= maxWorkers) {
                throw IllegalStateException("Набор закрыт ($maxWorkers/$maxWorkers)")
            }

            currentUsers.add(me)
            val timeStamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
            currentLogs.add("$me [$timeStamp]")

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
        return if (abs(amount - nearInt) < 0.001) {
            nearInt.toString()
        } else {
            String.format(Locale.getDefault(), "%.1f", amount)
        }
    }

    private fun formatHourVal(hrs: Double): String {
        val whole = hrs.toInt()
        return if (abs(hrs - whole) < 0.001) {
            whole.toString()
        } else {
            String.format(Locale.getDefault(), "%.1f", hrs)
        }
    }

    private fun formatDateShort(ms: Long): String {
        val sdf = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
        return sdf.format(Date(ms))
    }

    private fun showResult(order: MovingOrder, hours: Double) {
        val summary = if (order.orderType == "HOURLY") {
            val totalClient = hours * order.clientRatePerHour * order.workersCount
            val workerShare = hours * order.workerRatePerHour
            """
            Часов к расчёту: ${formatHourVal(hours)}
            Забрать с клиента: ${formatSum(totalClient)}
            Твоя доля: ${formatSum(workerShare)}
            """.trimIndent()
        } else {
            "Забрать с клиента: ${formatSum(order.fixedCash)}"
        }

        val cardLine = "Карта: ${order.cardNumber.ifBlank { "не указана" }}"

        AlertDialog.Builder(this@MainActivity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Заказ выполнен")
            .setMessage("$summary\n$cardLine")
            .setPositiveButton("ОК", null)
            .show()
    }

    // ---------------- ОТРИСОВКА ----------------

    private fun renderOrdersList() {
        if (!::ordersListLayout.isInitialized) return
        ordersListLayout.removeAllViews()

        val me = auth.currentUser?.email.orEmpty()
        val filtered = when (activeTab) {
            "MY_ADMIN" -> if (isCurrentUserAdmin) {
                ordersCache.filter { order -> order.adminEmail.equals(me, ignoreCase = true) }
            } else {
                ordersCache
            }
            "MY_ACTIVE" -> ordersCache.filter { order -> order.status == "IN_PROGRESS" && order.acceptedUsers.contains(me) }
            else -> ordersCache
        }

        if (filtered.isEmpty()) {
            val emptyCard = TextView(this).apply {
                text = "Заявок пока нет"
                textSize = 15f
                setTextColor(Color.parseColor("#9BA3B4"))
                setPadding(dp(16), dp(16), dp(16), dp(16))
                background = makeCardBg("#14171D", "#252B38")
            }
            ordersListLayout.addView(emptyCard)
            return
        }

        val nowMs = System.currentTimeMillis()
        for (order in filtered) {
            val showContactsInCard = isCurrentUserAdmin && activeTab == "MY_ADMIN"
            ordersListLayout.addView(buildCardView(order, nowMs, showContactsInCard = showContactsInCard))
        }
    }

    private fun buildCardView(order: MovingOrder, nowMs: Long, showContactsInCard: Boolean): View {
        val me = auth.currentUser?.email.orEmpty()
        val hasAccepted = order.acceptedUsers.any { it.equals(me, ignoreCase = true) }
        val canSeeFullDetails = isCurrentUserAdmin || hasAccepted

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(14))
            background = makeCardBg("#14171D", "#252B38")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }

        val statusTextStr = when (order.status) {
            "IN_PROGRESS" -> "• В работе"
            "DONE" -> "• Выполнена"
            else -> "• Новая"
        }
        val statusClr = when (order.status) {
            "IN_PROGRESS" -> Color.parseColor("#F59E0B")
            "DONE" -> Color.parseColor("#10B981")
            else -> Color.parseColor("#60A5FA")
        }

        val topLine = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val statusTv = TextView(this).apply {
            val modeName = if (order.orderType == "HOURLY") "Почасовка" else "Ставка"
            text = "$statusTextStr  ($modeName, мест: ${order.acceptedUsers.size}/${order.workersCount})"
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(statusClr)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val dateTv = TextView(this).apply {
            text = if (order.createdAt > 0L) formatDateShort(order.createdAt) else ""
            textSize = 12f
            setTextColor(Color.parseColor("#8D96A8"))
        }

        topLine.addView(statusTv)
        topLine.addView(dateTv)

        val titleTv = TextView(this).apply {
            text = order.title
            textSize = 16f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, dp(6), 0, dp(4))
        }

        val adminTv = TextView(this).apply {
            visibility = if (order.adminEmail.isBlank()) View.GONE else View.VISIBLE
            text = "Админ: ${order.adminEmail}"
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, dp(4))
        }

        val logList = if (order.acceptLogs.isNotEmpty()) order.acceptLogs else order.acceptedUsers
        val acceptedTv = TextView(this).apply {
            visibility = if (logList.isEmpty()) View.GONE else View.VISIBLE
            text = "Приняли (${order.acceptedUsers.size}/${order.workersCount}): ${logList.joinToString(", ")}"
            textSize = 12f
            setTextColor(Color.parseColor("#F59E0B"))
            setPadding(0, 0, 0, dp(6))
        }

        card.addView(topLine)
        card.addView(titleTv)
        card.addView(adminTv)
        card.addView(acceptedTv)

        if (showContactsInCard && order.acceptedUsers.isNotEmpty()) {
            val contactsBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = makeCardBg("#10131A", "#2E394B")
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }

            val boxHeader = TextView(this).apply {
                text = "Приняли заказ (ТПА, ссылка, тел, метро):"
                textSize = 12f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(Color.parseColor("#93C5FD"))
                setPadding(0, 0, 0, dp(4))
            }
            contactsBox.addView(boxHeader)

            for (loginItem in order.acceptedUsers) {
                val info = workersMap[loginItem.trim().lowercase(Locale.getDefault())]
                val tpaHeader = if (info?.tpaLabel.isNullOrBlank()) loginItem else "${info?.tpaLabel} ($loginItem)"
                val linkStr = info?.telegram.orEmpty().ifBlank { "—" }
                val phoneStr = info?.phone.orEmpty()
                val metroStr = info?.metro.orEmpty().ifBlank { "—" }

                val itemBlock = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, dp(4), 0, dp(6))
                }

                val loginLine = TextView(this).apply {
                    text = "• $tpaHeader"
                    textSize = 13f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.WHITE)
                }

                val linkLine = TextView(this).apply {
                    text = "   Ссылка: $linkStr"
                    textSize = 12f
                    setTextColor(Color.parseColor("#CBD5E1"))
                }

                val phoneLine = TextView(this).apply {
                    text = if (phoneStr.isBlank()) "   Тел: —" else "   Тел: $phoneStr (нажми для звонка)"
                    textSize = 12f
                    setTextColor(if (phoneStr.isBlank()) Color.parseColor("#94A3B8") else Color.parseColor("#34D399"))
                    if (phoneStr.isNotBlank()) {
                        setOnClickListener {
                            val callIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phoneStr"))
                            startActivity(callIntent)
                        }
                    }
                }

                val metroLine = TextView(this).apply {
                    text = "   Метро: $metroStr"
                    textSize = 12f
                    setTextColor(Color.parseColor("#FBBF24"))
                }

                itemBlock.addView(loginLine)
                itemBlock.addView(linkLine)
                itemBlock.addView(phoneLine)
                itemBlock.addView(metroLine)
                itemBlock.addView(Button(this).apply {
                    text = "Опоздал (−0.3)"
                    setTextColor(Color.WHITE)
                    background = makeBtnBg("#5C1D24")
                    setOnClickListener {
                        AlertDialog.Builder(this@MainActivity)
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
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = makeCardBg("#0F1218", "#202633")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2); bottomMargin = dp(8) }
        }

        val calcTv = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#E5E9F0"))
            setLineSpacing(dp(3).toFloat(), 1f)
        }

        val cardTv = TextView(this).apply {
            val cardValue = order.cardNumber.ifBlank { "не указана" }
            text = "Карта: $cardValue"
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#93C5FD"))
            setPadding(0, dp(6), 0, 0)
        }

        if (!canSeeFullDetails) {
            if (order.orderType == "FIXED") {
                calcTv.text = "Режим: Ставка • Детали откроются после принятия заказа"
            } else {
                calcTv.text = "Ставка грузчика: ${formatSum(order.workerRatePerHour)}/ч • Детали откроются после принятия заказа"
            }
            calcBox.addView(calcTv)
        } else {
            if (order.orderType == "FIXED") {
                calcTv.text = "Касса: ${formatSum(order.fixedCash)}"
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

                calcTv.text = buildString {
                    appendLine(timerStatus)
                    appendLine("С клиента (${formatSum(order.clientRatePerHour)}/ч × ${order.workersCount}): ${formatSum(clientSum)}")
                    append("Забрать грузчикам (${formatSum(order.workerRatePerHour)}/ч): ${formatSum(workerSum)} (по ${formatSum(perPerson)} на чел.)")
                }
            }

            calcBox.addView(calcTv)
            calcBox.addView(cardTv)
        }

        card.addView(calcBox)
        card.addView(buildCardActions(order))

        return card
    }

    private fun buildCardActions(order: MovingOrder): View {
        val me = auth.currentUser?.email.orEmpty()
        val alreadyJoined = order.acceptedUsers.contains(me)
        val hasFreePlaces = order.acceptedUsers.size < order.workersCount

        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val topActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        if (order.status != "DONE") {
            if (!alreadyJoined && hasFreePlaces) {
                val acceptBtn = Button(this).apply {
                    text = "ПРИНЯТЬ (${order.acceptedUsers.size}/${order.workersCount})"
                    setTextColor(Color.WHITE)
                    setTypeface(Typeface.DEFAULT_BOLD)
                    background = makeBtnBg("#2563EB")
                    layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                        marginEnd = dp(6)
                    }
                    setOnClickListener { acceptOrderSlot(order) }
                }
                topActions.addView(acceptBtn)
            } else if (!hasFreePlaces && !alreadyJoined) {
                val closedLabel = TextView(this).apply {
                    text = "Набор закрыт (${order.acceptedUsers.size}/${order.workersCount})"
                    textSize = 12f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor("#9BA3B4"))
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                        marginEnd = dp(6)
                    }
                }
                topActions.addView(closedLabel)
            }

            if (alreadyJoined || isCurrentUserAdmin) {
                val startedMs = order.startedAt
                val actionBtn = Button(this).apply {
                    text = if (startedMs == null) "СТАРТ" else "ЗАВЕРШИТЬ"
                    setTextColor(Color.WHITE)
                    setTypeface(Typeface.DEFAULT_BOLD)
                    background = makeBtnBg(if (startedMs == null) "#D97706" else "#1D4ED8")
                    layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
                    setOnClickListener {
                        val ref = db.collection("orders").document(order.id)
                        if (startedMs == null) {
                            ref.update(
                                mapOf(
                                    "status" to "IN_PROGRESS",
                                    "startedAt" to System.currentTimeMillis()
                                )
                            ).addOnFailureListener { err -> showToast("Ошибка старта: ${err.message}") }
                        } else {
                            AlertDialog.Builder(this@MainActivity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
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
                                    if (order.orderType == "HOURLY") {
                                        patch["lockedHours"] = finalHrs
                                    }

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
                topActions.addView(actionBtn)
            }
        }

        val bottomActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }

        val detailsBtn = Button(this).apply {
            text = "РАСЧЁТ / ЛОГИ"
            setTextColor(Color.WHITE)
            setTypeface(Typeface.DEFAULT_BOLD)
            background = makeBtnBg("#0F766E")
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener { openDetailsDialog(order, System.currentTimeMillis()) }
        }

        bottomActions.addView(detailsBtn)

        if (isSuperAdmin) {
            val deleteBtn = Button(this).apply {
                text = "УДАЛИТЬ"
                setTextColor(Color.WHITE)
                setTypeface(Typeface.DEFAULT_BOLD)
                background = makeBtnBg("#5C1D24")
                layoutParams = LinearLayout.LayoutParams(dp(96), dp(40))
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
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
            }
            bottomActions.addView(deleteBtn)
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
            order.acceptedUsers.joinToString("\n\n") { uLogin ->
                if (isCurrentUserAdmin) {
                    "• ${formatWorkerSummary(uLogin)}"
                } else {
                    "• $uLogin"
                }
            }
        } else if (order.acceptLogs.isNotEmpty()) {
            order.acceptLogs.joinToString("\n") { logEntry -> "• $logEntry" }
        } else {
            "• Пока никто не принял"
        }

        val cardText = if (canSeeFullDetails) order.cardNumber.ifBlank { "не указана" } else "скрыто до принятия"
        val adminText = order.adminEmail.ifBlank { "не указан" }

        val body = if (!canSeeFullDetails) {
            buildString {
                appendLine("Админ: $adminText")
                appendLine("Режим: ${if (order.orderType == "FIXED") "Ставка" else "Почасовка"}")
                appendLine("Мест: ${order.acceptedUsers.size}/${order.workersCount}")
                appendLine("Полный расчёт и карта откроются после нажатия ПРИНЯТЬ.")
                appendLine()
                appendLine("Приняли:")
                append(peopleBlock)
            }
        } else if (order.orderType == "FIXED") {
            buildString {
                appendLine("Админ: $adminText")
                appendLine("Режим: Ставка")
                appendLine("Мест: ${order.acceptedUsers.size}/${order.workersCount}")
                appendLine("Касса: ${formatSum(order.fixedCash)}")
                appendLine()
                appendLine("Приняли:")
                appendLine(peopleBlock)
                appendLine()
                append("Карта: $cardText")
            }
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

            buildString {
                appendLine("Админ: $adminText")
                appendLine("Режим: Почасовка")
                appendLine("Факт время: $factTimeText")
                appendLine("К расчёту: ${formatHourVal(hoursVal)} ч (мин. 2 ч, шаг 0.5 ч)")
                appendLine("Мест: ${order.acceptedUsers.size}/${order.workersCount}")
                appendLine()
                appendLine("С клиента (${formatSum(order.clientRatePerHour)}/ч): ${formatSum(clientSum)}")
                appendLine("Забрать грузчикам (${formatSum(order.workerRatePerHour)}/ч): ${formatSum(workerSum)}")
                appendLine("На каждого грузчика: ${formatSum(perWorker)}")
                appendLine()
                appendLine("Приняли:")
                appendLine(peopleBlock)
                appendLine()
                append("Карта: $cardText")
            }
        }

        AlertDialog.Builder(this@MainActivity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Детали и логи")
            .setMessage(body)
            .setPositiveButton("ОК", null)
            .show()
    }

    // ---------------- ХЕЛПЕРЫ ----------------

    private fun EditText.applyDarkStyle() {
        setTextColor(Color.WHITE)
        setHintTextColor(Color.parseColor("#8892A6"))
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = makeCardBg("#222733", "#363E52")
    }

    private fun makeBtnBg(hex: String): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(8).toFloat()
            setColor(Color.parseColor(hex))
        }
    }

    private fun makeCardBg(fillHex: String, borderHex: String): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(10).toFloat()
            setColor(Color.parseColor(fillHex))
            setStroke(dp(1), Color.parseColor(borderHex))
        }
    }

    private fun dp(px: Int): Int = (px * resources.displayMetrics.density).toInt()

    private fun showToast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }
}
