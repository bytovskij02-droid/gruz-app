package com.gruz.app

import android.Manifest
import android.app.AlertDialog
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
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.text.InputType
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.ktx.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.ktx.firestore
import com.google.firebase.ktx.Firebase
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

class MainActivity : AppCompatActivity() {

    private val auth: FirebaseAuth by lazy { Firebase.auth }
    private val db: FirebaseFirestore by lazy { Firebase.firestore }

    private val channelId = "gruz_app_alerts_v1"
    private val supportUrl = "https://t.me/yuzikn"

    private lateinit var drawerLayout: DrawerLayout
    private lateinit var mainContentContainer: LinearLayout
    private lateinit var drawerPanel: LinearLayout

    // Шапка профиля и статистика в меню
    private lateinit var avatarView: ImageView
    private lateinit var emailTextView: TextView
    private lateinit var roleTextView: TextView
    private lateinit var ratingTextView: TextView
    private lateinit var tvStatOrders: TextView
    private lateinit var tvStatInWork: TextView
    private lateinit var tvStatAdminMine: TextView
    private lateinit var soundSwitch: SwitchCompat
    private lateinit var adminPanelBlock: LinearLayout

    // Текущее состояние пользователя и списков
    private var currentUserEmail: String = ""
    private var currentRole: String = "worker" // worker | admin | superadmin
    private var currentRating: Double = 4.0
    private var soundEnabled: Boolean = true
    private var allOrdersDocs: List<DocumentSnapshot> = emptyList()
    private var currentSection: String = "feed" // feed | my_work | admin_orders | users

    private var userDocListener: ListenerRegistration? = null
    private var ordersListener: ListenerRegistration? = null

    private val pickPhotoLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            uploadAvatarBase64(uri)
        }
    }

    private val requestNotificationPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(
                this,
                "Разрешение на уведомления не выдано — звук и пуши могут быть отключены",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        createNotificationChannel()
        requestNotificationPermissionIfNeeded()

        buildScreenLayout()
        supportActionBar?.title = "gruz-app"

        val currentUser = auth.currentUser
        if (currentUser == null) {
            showAuthScreen()
        } else {
            attachUserAndOrderListeners(currentUser.email.orEmpty())
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        userDocListener?.remove()
        ordersListener?.remove()
    }

    // ==================== ЦВЕТА И СТИЛИЗАЦИЯ ====================

    private object Palette {
        val screenBg = Color.parseColor("#080A0F")       // Глубокий тёмный фон экрана
        val drawerBg = Color.parseColor("#121620")       // Графитовая панель бокового меню
        val cardBg = Color.parseColor("#1A202E")         // Карточка статистики / элементов
        val buttonDark = Color.parseColor("#181D29")     // Тёмная кнопка меню
        val buttonBorder = Color.parseColor("#2A3347")   // Тонкая обводка карточек и кнопок
        val accentBlue = Color.parseColor("#2563EB")     // + СОЗДАТЬ ЗАЯВКУ
        val accentIndigo = Color.parseColor("#1E3A8A")   // МОИ ЗАКАЗЫ (АДМИН)
        val accentGreen = Color.parseColor("#0F766E")    // ДОБАВИТЬ ПОЛЬЗОВАТЕЛЯ
        val accentRed = Color.parseColor("#991B1B")      // ВЫЙТИ / ОПОЗДАЛ
        val textPrimary = Color.parseColor("#F8FAFC")
        val textSecondary = Color.parseColor("#94A3B8")
        val textGold = Color.parseColor("#FBBF24")
    }

    private fun makeRoundedBg(
        fillColor: Int,
        strokeColor: Int = Color.TRANSPARENT,
        strokeWidthPx: Int = 0,
        radiusDp: Float = 10f
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fillColor)
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeWidthPx > 0) {
                setStroke(dp(strokeWidthPx.toFloat()), strokeColor)
            }
        }
    }

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).toInt()

    // ==================== ОСНОВНОЙ КАРКАС И БОКОВОЕ МЕНЮ ====================

    private fun buildScreenLayout() {
        drawerLayout = DrawerLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Palette.screenBg)
            setScrimColor(Color.parseColor("#AA000000"))
        }

        // Правая / основная рабочая область
        val rightContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = DrawerLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Palette.screenBg)
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            setBackgroundColor(Palette.drawerBg)
        }

        val btnMenu = Button(this).apply {
            text = "☰  МЕНЮ"
            setTextColor(Palette.textPrimary)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            background = makeRoundedBg(Palette.cardBg, Palette.buttonBorder, 1, 8f)
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
            setOnClickListener {
                if (auth.currentUser != null) {
                    drawerLayout.openDrawer(GravityCompat.START)
                } else {
                    showAuthScreen()
                }
            }
        }

        val tvTitle = TextView(this).apply {
            text = "gruz-app"
            setTextColor(Palette.textPrimary)
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12f), 0, 0, 0)
        }

        topBar.addView(btnMenu)
        topBar.addView(tvTitle)
        rightContainer.addView(topBar)

        val contentScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Palette.screenBg)
            isFillViewport = true
        }

        mainContentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setPadding(dp(14f), dp(14f), dp(14f), dp(24f))
            setBackgroundColor(Palette.screenBg)
        }

        contentScroll.addView(mainContentContainer)
        rightContainer.addView(contentScroll)
        drawerLayout.addView(rightContainer)

        // Выездное левое меню (отличается по цвету от основного фона)
        val drawerScroll = ScrollView(this).apply {
            layoutParams = DrawerLayout.LayoutParams(
                dp(300f),
                ViewGroup.LayoutParams.MATCH_PARENT,
                GravityCompat.START
            )
            setBackgroundColor(Palette.drawerBg)
        }

        drawerPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setPadding(dp(14f), dp(16f), dp(14f), dp(24f))
            setBackgroundColor(Palette.drawerBg)
        }

        buildDrawerContent()
        drawerScroll.addView(drawerPanel)
        drawerLayout.addView(drawerScroll)

        setContentView(drawerLayout)
    }

    private fun buildDrawerContent() {
        drawerPanel.removeAllViews()

        // Карточка профиля + блок статистики под фото
        val profileCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBg(Palette.cardBg, Palette.buttonBorder, 1, 12f)
            setPadding(dp(12f), dp(12f), dp(12f), dp(12f))
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        avatarView = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(64f), dp(64f))
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(Color.parseColor("#262F42"))
        }

        val infoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(12f), 0, 0, 0)
        }

        emailTextView = TextView(this).apply {
            text = currentUserEmail.ifEmpty { "Гость" }
            setTextColor(Palette.textPrimary)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
        }

        roleTextView = TextView(this).apply {
            text = formatRoleLabel(currentRole)
            setTextColor(Palette.textSecondary)
            textSize = 12f
        }

        ratingTextView = TextView(this).apply {
            text = String.format(Locale.US, "★ %.1f", currentRating)
            setTextColor(Palette.textGold)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(2f), 0, dp(4f))
        }

        val btnUploadPhoto = Button(this).apply {
            text = "ЗАГРУЗИТЬ ФОТО"
            setTextColor(Palette.textPrimary)
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            background = makeRoundedBg(Palette.drawerBg, Palette.buttonBorder, 1, 6f)
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            setOnClickListener {
                pickPhotoLauncher.launch("image/*")
            }
        }

        infoCol.addView(emailTextView)
        infoCol.addView(roleTextView)
        infoCol.addView(ratingTextView)
        infoCol.addView(btnUploadPhoto)

        topRow.addView(avatarView)
        topRow.addView(infoCol)
        profileCard.addView(topRow)

        // 3 колонки статистики под фото
        val statsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12f) }
        }

        val stat1 = createStatBox("0", "Заявки") { tv -> tvStatOrders = tv }
        val stat2 = createStatBox("0", "В работе") { tv -> tvStatInWork = tv }
        val stat3 = createStatBox("0", "Мои (адм)") { tv -> tvStatAdminMine = tv }

        statsRow.addView(stat1)
        statsRow.addView(stat2)
        statsRow.addView(stat3)
        profileCard.addView(statsRow)

        drawerPanel.addView(profileCard)

        // Переключатель звука уведомлений
        val soundRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10f) }
            setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
        }

        val tvSound = TextView(this).apply {
            text = "Звук уведомлений"
            setTextColor(Palette.textPrimary)
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        soundSwitch = SwitchCompat(this).apply {
            isChecked = soundEnabled
            setOnCheckedChangeListener { _, isChecked ->
                soundEnabled = isChecked
                val uid = auth.currentUser?.uid
                if (uid != null) {
                    db.collection("users").document(uid)
                        .update("soundEnabled", isChecked)
                }
            }
        }

        soundRow.addView(tvSound)
        soundRow.addView(soundSwitch)
        drawerPanel.addView(soundRow)

        // Кнопки навигации
        addDrawerNavButton("ЛЕНТА ЗАЯВОК", Palette.buttonDark) {
            currentSection = "feed"
            drawerLayout.closeDrawer(GravityCompat.START)
            renderCurrentSection()
        }

        addDrawerNavButton("МОИ В РАБОТЕ", Palette.buttonDark) {
            currentSection = "my_work"
            drawerLayout.closeDrawer(GravityCompat.START)
            renderCurrentSection()
        }

        // Блок панели управления для админа / суперадмина
        adminPanelBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12f) }
            visibility = if (isAdminOrSuper()) View.VISIBLE else View.GONE
        }

        val tvAdminHeader = TextView(this).apply {
            text = "ПАНЕЛЬ УПРАВЛЕНИЯ"
            setTextColor(Palette.textSecondary)
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(2f), 0, 0, dp(6f))
        }
        adminPanelBlock.addView(tvAdminHeader)

        val btnCreateOrder = Button(this).apply {
            text = "+ СОЗДАТЬ ЗАЯВКУ"
            setTextColor(Palette.textPrimary)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            background = makeRoundedBg(Palette.accentBlue, Color.TRANSPARENT, 0, 8f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(44f)
            ).apply { bottomMargin = dp(8f) }
            setPadding(dp(14f), 0, dp(14f), 0)
            setOnClickListener {
                drawerLayout.closeDrawer(GravityCompat.START)
                showCreateOrderDialog()
            }
        }

        val btnMyAdminOrders = Button(this).apply {
            text = "МОИ ЗАКАЗЫ (АДМИН)"
            setTextColor(Palette.textPrimary)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            background = makeRoundedBg(Palette.accentIndigo, Color.TRANSPARENT, 0, 8f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(44f)
            ).apply { bottomMargin = dp(8f) }
            setPadding(dp(14f), 0, dp(14f), 0)
            setOnClickListener {
                currentSection = "admin_orders"
                drawerLayout.closeDrawer(GravityCompat.START)
                renderCurrentSection()
            }
        }

        val btnAddUser = Button(this).apply {
            text = "ДОБАВИТЬ ПОЛЬЗОВАТЕЛЯ"
            setTextColor(Palette.textPrimary)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            background = makeRoundedBg(Palette.accentGreen, Color.TRANSPARENT, 0, 8f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(44f)
            ).apply { bottomMargin = dp(8f) }
            setPadding(dp(14f), 0, dp(14f), 0)
            setOnClickListener {
                drawerLayout.closeDrawer(GravityCompat.START)
                showAddUserDialog()
            }
        }

        val btnUsersList = Button(this).apply {
            text = "ПОЛЬЗОВАТЕЛИ (ТПА / МЕТРО)"
            setTextColor(Palette.textPrimary)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            background = makeRoundedBg(Palette.buttonDark, Palette.buttonBorder, 1, 8f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(44f)
            ).apply { bottomMargin = dp(8f) }
            setPadding(dp(14f), 0, dp(14f), 0)
            setOnClickListener {
                currentSection = "users"
                drawerLayout.closeDrawer(GravityCompat.START)
                renderCurrentSection()
            }
        }

        adminPanelBlock.addView(btnCreateOrder)
        adminPanelBlock.addView(btnMyAdminOrders)
        adminPanelBlock.addView(btnAddUser)
        adminPanelBlock.addView(btnUsersList)
        drawerPanel.addView(adminPanelBlock)

        // Помощь и выход
        addDrawerNavButton("ПОМОЩЬ (@YUZIKN)", Palette.buttonDark) {
            drawerLayout.closeDrawer(GravityCompat.START)
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(supportUrl)))
        }

        val btnLogout = Button(this).apply {
            text = "ВЫЙТИ"
            setTextColor(Palette.textPrimary)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            background = makeRoundedBg(Palette.accentRed, Color.TRANSPARENT, 0, 8f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(44f)
            ).apply { topMargin = dp(6f) }
            setPadding(dp(14f), 0, dp(14f), 0)
            setOnClickListener {
                drawerLayout.closeDrawer(GravityCompat.START)
                userDocListener?.remove()
                ordersListener?.remove()
                auth.signOut()
                showAuthScreen()
            }
        }
        drawerPanel.addView(btnLogout)

        recalculateStatsCounters()
    }

    private fun createStatBox(
        initialValue: String,
        label: String,
        bindTextView: (TextView) -> Unit
    ): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(4f)
                marginStart = dp(4f)
            }
            background = makeRoundedBg(Palette.drawerBg, Palette.buttonBorder, 1, 8f)
            setPadding(dp(6f), dp(8f), dp(6f), dp(8f))

            val tvValue = TextView(this@MainActivity).apply {
                text = initialValue
                setTextColor(Palette.textPrimary)
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
            }
            val tvLabel = TextView(this@MainActivity).apply {
                text = label
                setTextColor(Palette.textSecondary)
                textSize = 11f
                gravity = Gravity.CENTER
            }
            bindTextView(tvValue)
            addView(tvValue)
            addView(tvLabel)
        }
    }

    private fun addDrawerNavButton(title: String, bgColor: Int, onClick: () -> Unit) {
        val btn = Button(this).apply {
            text = title
            setTextColor(Palette.textPrimary)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            background = makeRoundedBg(bgColor, Palette.buttonBorder, 1, 8f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(44f)
            ).apply { topMargin = dp(8f) }
            setPadding(dp(14f), 0, dp(14f), 0)
            setOnClickListener { onClick() }
        }
        drawerPanel.addView(btn)
    }

    // ==================== АВТОРИЗАЦИЯ И ПРОФИЛЬ FIRESTORE ====================

    private fun showAuthScreen() {
        mainContentContainer.removeAllViews()

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBg(Palette.cardBg, Palette.buttonBorder, 1, 12f)
            setPadding(dp(16f), dp(16f), dp(16f), dp(16f))
        }

        val tvHeader = TextView(this).apply {
            text = "Вход в gruz-app"
            setTextColor(Palette.textPrimary)
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
        }

        val etEmail = EditText(this).apply {
            hint = "Email"
            setHintTextColor(Palette.textSecondary)
            setTextColor(Palette.textPrimary)
            inputType = InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12f) }
        }

        val etPassword = EditText(this).apply {
            hint = "Пароль"
            setHintTextColor(Palette.textSecondary)
            setTextColor(Palette.textPrimary)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8f) }
        }

        val btnLogin = Button(this).apply {
            text = "ВОЙТИ"
            setTextColor(Palette.textPrimary)
            typeface = Typeface.DEFAULT_BOLD
            background = makeRoundedBg(Palette.accentBlue, Color.TRANSPARENT, 0, 8f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(46f)
            ).apply { topMargin = dp(14f) }
            setOnClickListener {
                val email = etEmail.text.toString().trim()
                val pass = etPassword.text.toString()
                if (email.isEmpty() || pass.isEmpty()) {
                    Toast.makeText(this@MainActivity, "Введите email и пароль", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                auth.signInWithEmailAndPassword(email, pass)
                    .addOnSuccessListener { result ->
                        val signedEmail = result.user?.email.orEmpty()
                        attachUserAndOrderListeners(signedEmail)
                    }
                    .addOnFailureListener { e ->
                        Toast.makeText(this@MainActivity, "Ошибка входа: ${e.message}", Toast.LENGTH_LONG).show()
                    }
            }
        }

        card.addView(tvHeader)
        card.addView(etEmail)
        card.addView(etPassword)
        card.addView(btnLogin)
        mainContentContainer.addView(card)
    }

    private fun resolveRoleForEmail(email: String, firestoreRole: String?): String {
        val lower = email.lowercase(Locale.ROOT)
        if (lower.startsWith("bytovskij02@") || lower == "bytovskij02") {
            return "superadmin"
        }
        return when (firestoreRole?.lowercase(Locale.ROOT)) {
            "superadmin" -> "superadmin"
            "admin" -> "admin"
            else -> "worker"
        }
    }

    private fun isAdminOrSuper(): Boolean = currentRole == "admin" || currentRole == "superadmin"

    private fun formatRoleLabel(role: String): String = when (role) {
        "superadmin" -> "Суперадмин"
        "admin" -> "Админ"
        else -> "Рабочий"
    }

    private fun attachUserAndOrderListeners(email: String) {
        val uid = auth.currentUser?.uid ?: return
        currentUserEmail = email
        currentRole = resolveRoleForEmail(email, null)

        userDocListener?.remove()
        ordersListener?.remove()

        val userRef = db.collection("users").document(uid)
        userDocListener = userRef.addSnapshotListener { snap, err ->
            if (err != null) return@addSnapshotListener

            if (snap == null || !snap.exists()) {
                val initialData = mapOf(
                    "email" to currentUserEmail,
                    "role" to currentRole,
                    "rating" to 4.0,
                    "completedCount" to 0,
                    "lateCount" to 0,
                    "soundEnabled" to true
                )
                userRef.set(initialData)
                currentRating = 4.0
                soundEnabled = true
            } else {
                currentRole = resolveRoleForEmail(
                    snap.getString("email") ?: currentUserEmail,
                    snap.getString("role")
                )
                currentRating = snap.getDouble("rating") ?: 4.0
                soundEnabled = snap.getBoolean("soundEnabled") ?: true
                val photoBase64 = snap.getString("photoBase64")
                if (!photoBase64.isNullOrBlank()) {
                    decodeBase64Bitmap(photoBase64)?.let { bmp ->
                        avatarView.setImageBitmap(bmp)
                    }
                }
            }

            buildDrawerContent()
            renderCurrentSection()
        }

        // Живой слушатель заказов — при создании, закрытии или удалении заказа счётчики обновляются сразу
        ordersListener = db.collection("orders")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .addSnapshotListener { snaps, err ->
                if (err != null || snaps == null) return@addSnapshotListener
                allOrdersDocs = snaps.documents
                recalculateStatsCounters()
                renderCurrentSection()
            }
    }

    // ==================== ПОДСЧЁТ СТАТИСТИКИ ПОД ФОТО ====================

    private fun recalculateStatsCounters() {
        if (!::tvStatOrders.isInitialized) return

        val myEmail = currentUserEmail.lowercase(Locale.ROOT)
        val myUid = auth.currentUser?.uid.orEmpty()

        val openOrdersCount = allOrdersDocs.count { doc ->
            val status = (doc.getString("status") ?: "open").lowercase(Locale.ROOT)
            status == "open"
        }

        val myInWorkCount = allOrdersDocs.count { doc ->
            val status = (doc.getString("status") ?: "open").lowercase(Locale.ROOT)
            val assignedEmail = (doc.getString("assignedEmail") ?: "").lowercase(Locale.ROOT)
            val assignedUid = doc.getString("assignedUid") ?: ""
            status == "in_work" && (
                (myEmail.isNotEmpty() && assignedEmail == myEmail) ||
                    (myUid.isNotEmpty() && assignedUid == myUid)
                )
        }

        val myAdminOrdersCount = allOrdersDocs.count { doc ->
            val status = (doc.getString("status") ?: "open").lowercase(Locale.ROOT)
            val createdByEmail = (doc.getString("createdByEmail") ?: "").lowercase(Locale.ROOT)
            val createdByUid = doc.getString("createdByUid") ?: ""
            status != "closed" && (
                (myEmail.isNotEmpty() && createdByEmail == myEmail) ||
                    (myUid.isNotEmpty() && createdByUid == myUid)
                )
        }

        tvStatOrders.text = openOrdersCount.toString()
        tvStatInWork.text = myInWorkCount.toString()
        tvStatAdminMine.text = myAdminOrdersCount.toString()
    }

    // ==================== ЭКРАНЫ ЗАЯВОК И ПОЛЬЗОВАТЕЛЕЙ ====================

    private fun renderCurrentSection() {
        if (auth.currentUser == null) {
            showAuthScreen()
            return
        }

        mainContentContainer.removeAllViews()

        when (currentSection) {
            "my_work" -> renderOrdersList("МОИ В РАБОТЕ") { doc ->
                val status = (doc.getString("status") ?: "open").lowercase(Locale.ROOT)
                val assignedEmail = (doc.getString("assignedEmail") ?: "").lowercase(Locale.ROOT)
                val assignedUid = doc.getString("assignedUid") ?: ""
                status == "in_work" && (
                    assignedEmail == currentUserEmail.lowercase(Locale.ROOT) ||
                        assignedUid == auth.currentUser?.uid
                    )
            }

            "admin_orders" -> renderOrdersList("МОИ ЗАКАЗЫ (АДМИН)") { doc ->
                val status = (doc.getString("status") ?: "open").lowercase(Locale.ROOT)
                val createdByEmail = (doc.getString("createdByEmail") ?: "").lowercase(Locale.ROOT)
                val createdByUid = doc.getString("createdByUid") ?: ""
                status != "closed" && (
                    createdByEmail == currentUserEmail.lowercase(Locale.ROOT) ||
                        createdByUid == auth.currentUser?.uid
                    )
            }

            "users" -> renderUsersList()
            else -> renderOrdersList("ЛЕНТА ЗАЯВОК") { doc ->
                val status = (doc.getString("status") ?: "open").lowercase(Locale.ROOT)
                status == "open"
            }
        }
    }

    private fun renderOrdersList(sectionTitle: String, predicate: (DocumentSnapshot) -> Boolean) {
        val header = TextView(this).apply {
            text = sectionTitle
            setTextColor(Palette.textPrimary)
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(10f))
        }
        mainContentContainer.addView(header)

        val filtered = allOrdersDocs.filter(predicate)
        if (filtered.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = "Заявок пока нет"
                setTextColor(Palette.textSecondary)
                textSize = 14f
                setPadding(0, dp(8f), 0, dp(8f))
            }
            mainContentContainer.addView(emptyTv)
            return
        }

        filtered.forEach { doc ->
            mainContentContainer.addView(buildOrderCard(doc))
        }
    }

    private fun buildOrderCard(doc: DocumentSnapshot): View {
        val orderId = doc.id
        val title = doc.getString("title") ?: "Заявка"
        val details = doc.getString("details") ?: ""
        val status = (doc.getString("status") ?: "open").lowercase(Locale.ROOT)
        val assignedEmail = doc.getString("assignedEmail") ?: "Не назначен"
        val assignedUid = doc.getString("assignedUid")

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeRoundedBg(Palette.cardBg, Palette.buttonBorder, 1, 10f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10f) }
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
        }

        val tvTitle = TextView(this).apply {
            text = title
            setTextColor(Palette.textPrimary)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
        }

        val tvMeta = TextView(this).apply {
            text = "Статус: $status  •  Исполнитель: $assignedEmail"
            setTextColor(Palette.textSecondary)
            textSize = 12f
            setPadding(0, dp(4f), 0, 0)
        }

        card.addView(tvTitle)
        if (details.isNotBlank()) {
            val tvDetails = TextView(this).apply {
                text = details
                setTextColor(Palette.textPrimary)
                textSize = 13f
                setPadding(0, dp(6f), 0, 0)
            }
            card.addView(tvDetails)
        }
        card.addView(tvMeta)

        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10f) }
        }

        // Взять в работу открытую заявку
        if (status == "open") {
            val btnTake = Button(this).apply {
                text = "ВЗЯТЬ В РАБОТУ"
                setTextColor(Palette.textPrimary)
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                background = makeRoundedBg(Palette.accentBlue, Color.TRANSPARENT, 0, 6f)
                layoutParams = LinearLayout.LayoutParams(0, dp(38f), 1f).apply { marginEnd = dp(6f) }
                setOnClickListener {
                    val uid = auth.currentUser?.uid ?: return@setOnClickListener
                    db.collection("orders").document(orderId)
                        .update(
                            mapOf(
                                "status" to "in_work",
                                "assignedUid" to uid,
                                "assignedEmail" to currentUserEmail
                            )
                        )
                        .addOnSuccessListener {
                            recalculateStatsCounters()
                            notifyLocal("Заявка взята в работу", title)
                        }
                }
            }
            actionsRow.addView(btnTake)
        }

        // Завершить заказ (+0.1 к рейтингу исполнителя и закрытие заказа)
        if (status != "closed") {
            val btnComplete = Button(this).apply {
                text = "ЗАВЕРШИТЬ (+0.1)"
                setTextColor(Palette.textPrimary)
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                background = makeRoundedBg(Palette.accentGreen, Color.TRANSPARENT, 0, 6f)
                layoutParams = LinearLayout.LayoutParams(0, dp(38f), 1f).apply { marginEnd = dp(6f) }
                setOnClickListener {
                    completeOrderAndReward(orderId, title, assignedUid)
                }
            }
            actionsRow.addView(btnComplete)
        }

        // Кнопка штрафа за опоздание (-0.3) для админа / суперадмина
        if (isAdminOrSuper() && status != "closed") {
            val btnLate = Button(this).apply {
                text = "ОПОЗДАЛ (−0.3)"
                setTextColor(Palette.textPrimary)
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                background = makeRoundedBg(Palette.accentRed, Color.TRANSPARENT, 0, 6f)
                layoutParams = LinearLayout.LayoutParams(0, dp(38f), 1f)
                setOnClickListener {
                    applyLatePenalty(orderId, assignedUid, assignedEmail)
                }
            }
            actionsRow.addView(btnLate)
        }

        if (actionsRow.childCount > 0) {
            card.addView(actionsRow)
        }

        return card
    }

    private fun completeOrderAndReward(orderId: String, title: String, assignedUid: String?) {
        val targetUid = assignedUid ?: auth.currentUser?.uid ?: return

        db.collection("orders").document(orderId)
            .update(
                mapOf(
                    "status" to "closed",
                    "closedAt" to FieldValue.serverTimestamp()
                )
            )
            .addOnSuccessListener {
                val userRef = db.collection("users").document(targetUid)
                db.runTransaction { tx ->
                    val snap = tx.get(userRef)
                    val current = snap.getDouble("rating") ?: 4.0
                    val nextRating = min(5.0, max(0.0, current + 0.1))
                    val completedCount = (snap.getLong("completedCount") ?: 0L) + 1L
                    tx.update(
                        userRef,
                        mapOf(
                            "rating" to nextRating,
                            "completedCount" to completedCount
                        )
                    )
                }.addOnSuccessListener {
                    recalculateStatsCounters()
                    notifyLocal("Заказ закрыт", "$title (+0.1 к рейтингу)")
                }
            }
    }

    private fun applyLatePenalty(orderId: String, assignedUid: String?, assignedEmail: String) {
        if (assignedUid.isNullOrBlank()) {
            Toast.makeText(this, "У заявки нет назначенного исполнителя", Toast.LENGTH_SHORT).show()
            return
        }

        val userRef = db.collection("users").document(assignedUid)
        db.runTransaction { tx ->
            val snap = tx.get(userRef)
            val current = snap.getDouble("rating") ?: 4.0
            val penalized = min(5.0, max(0.0, current - 0.3))
            val lateCount = (snap.getLong("lateCount") ?: 0L) + 1L
            tx.update(
                userRef,
                mapOf(
                    "rating" to penalized,
                    "lateCount" to lateCount
                )
            )
        }.addOnSuccessListener {
            db.collection("orders").document(orderId)
                .update("latePenalized", true)
            Toast.makeText(
                this,
                "Штраф −0.3 применён для $assignedEmail",
                Toast.LENGTH_SHORT
            ).show()
            notifyLocal("Отметка опоздания", "−0.3 к рейтингу ($assignedEmail)")
        }
    }

    private fun renderUsersList() {
        val header = TextView(this).apply {
            text = "ПОЛЬЗОВАТЕЛИ (ТПА / МЕТРО)"
            setTextColor(Palette.textPrimary)
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(10f))
        }
        mainContentContainer.addView(header)

        db.collection("users").get().addOnSuccessListener { snaps ->
            if (!isAdminOrSuper() && currentSection != "users") return@addOnSuccessListener
            snaps.documents.forEach { uDoc ->
                val uEmail = uDoc.getString("email") ?: "—"
                val uRole = formatRoleLabel(resolveRoleForEmail(uEmail, uDoc.getString("role")))
                val uRating = uDoc.getDouble("rating") ?: 4.0
                val zone = uDoc.getString("zone") ?: "ТПА / Метро не указано"

                val rowCard = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = makeRoundedBg(Palette.cardBg, Palette.buttonBorder, 1, 10f)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(8f) }
                    setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                }

                val tv1 = TextView(this).apply {
                    text = "$uEmail  •  $uRole"
                    setTextColor(Palette.textPrimary)
                    textSize = 14f
                    typeface = Typeface.DEFAULT_BOLD
                }
                val tv2 = TextView(this).apply {
                    text = String.format(Locale.US, "Рейтинг: ★ %.1f  •  %s", uRating, zone)
                    setTextColor(Palette.textSecondary)
                    textSize = 12f
                    setPadding(0, dp(4f), 0, 0)
                }

                rowCard.addView(tv1)
                rowCard.addView(tv2)
                mainContentContainer.addView(rowCard)
            }
        }
    }

    // ==================== ДИАЛОГИ СОЗДАНИЯ ЗАЯВКИ И ПОЛЬЗОВАТЕЛЯ ====================

    private fun showCreateOrderDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(10f), dp(18f), dp(6f))
        }

        val etTitle = EditText(this).apply {
            hint = "Название заявки (например: Сейф 300 кг, Салтовка)"
            inputType = InputType.TYPE_CLASS_TEXT
        }
        val etDetails = EditText(this).apply {
            hint = "Детали, адрес, время"
            inputType = InputType.TYPE_CLASS_TEXT
        }

        box.addView(etTitle)
        box.addView(etDetails)

        AlertDialog.Builder(this)
            .setTitle("Новая заявка")
            .setView(box)
            .setPositiveButton("Создать") { _, _ ->
                val title = etTitle.text.toString().trim()
                val details = etDetails.text.toString().trim()
                if (title.isEmpty()) {
                    Toast.makeText(this, "Укажите название заявки", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val uid = auth.currentUser?.uid.orEmpty()
                val orderData = mapOf(
                    "title" to title,
                    "details" to details,
                    "status" to "open",
                    "createdByUid" to uid,
                    "createdByEmail" to currentUserEmail,
                    "createdAt" to System.currentTimeMillis()
                )
                db.collection("orders").add(orderData).addOnSuccessListener {
                    recalculateStatsCounters()
                    notifyLocal("Новая заявка", title)
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showAddUserDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(10f), dp(18f), dp(6f))
        }

        val etEmail = EditText(this).apply {
            hint = "Email пользователя"
            inputType = InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        }
        val etRole = EditText(this).apply {
            hint = "Роль: worker или admin"
            setText("worker")
            inputType = InputType.TYPE_CLASS_TEXT
        }
        val etZone = EditText(this).apply {
            hint = "Район / метро (например: Салтовка / Героев Труда)"
            inputType = InputType.TYPE_CLASS_TEXT
        }

        box.addView(etEmail)
        box.addView(etRole)
        box.addView(etZone)

        AlertDialog.Builder(this)
            .setTitle("Добавить пользователя")
            .setView(box)
            .setPositiveButton("Сохранить") { _, _ ->
                val email = etEmail.text.toString().trim()
                val roleInput = etRole.text.toString().trim().lowercase(Locale.ROOT)
                val zone = etZone.text.toString().trim()
                if (email.isEmpty()) {
                    Toast.makeText(this, "Введите email", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val safeRole = if (roleInput == "admin") "admin" else "worker"
                val docId = email.lowercase(Locale.ROOT).replace("/", "_")
                db.collection("users").document(docId).set(
                    mapOf(
                        "email" to email,
                        "role" to resolveRoleForEmail(email, safeRole),
                        "rating" to 4.0,
                        "zone" to zone.ifEmpty { "Не указано" },
                        "soundEnabled" to true
                    )
                ).addOnSuccessListener {
                    Toast.makeText(this, "Пользователь добавлен", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    // ==================== ФОТО ПРОФИЛЯ (BASE64 В FIRESTORE) ====================

    private fun uploadAvatarBase64(uri: Uri) {
        val uid = auth.currentUser?.uid ?: return
        try {
            contentResolver.openInputStream(uri)?.use { stream ->
                val rawBitmap = BitmapFactory.decodeStream(stream) ?: return
                val scaled = Bitmap.createScaledBitmap(rawBitmap, 256, 256, true)
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 75, out)
                val base64Str = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)

                avatarView.setImageBitmap(scaled)
                db.collection("users").document(uid)
                    .update("photoBase64", base64Str)
                    .addOnSuccessListener {
                        Toast.makeText(this, "Фото обновлено", Toast.LENGTH_SHORT).show()
                    }
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Не удалось загрузить фото: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun decodeBase64Bitmap(base64: String): Bitmap? {
        return try {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Exception) {
            null
        }
    }

    // ==================== УВЕДОМЛЕНИЯ, ЗВУК И ВИБРАЦИЯ ====================

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                requestNotificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            val channel = NotificationChannel(
                channelId,
                "Уведомления gruz-app",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Оповещения по заявкам и рейтингу"
                enableVibration(true)
                setSound(soundUri, attrs)
            }

            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun notifyLocal(title: String, message: String) {
        if (soundEnabled) {
            triggerVibration()
            try {
                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                RingtoneManager.getRingtone(applicationContext, uri)?.play()
            } catch (_: Exception) {
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ActivityCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val notif = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(message)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()

        NotificationManagerCompat.from(this).notify((System.currentTimeMillis() % 100000).toInt(), notif)
    }

    private fun triggerVibration() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator.vibrate(
                    VibrationEffect.createOneShot(180, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            } else {
                @Suppress("DEPRECATION")
                val vib = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vib.vibrate(VibrationEffect.createOneShot(180, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vib.vibrate(180)
                }
            }
        } catch (_: Exception) {
        }
    }
}
