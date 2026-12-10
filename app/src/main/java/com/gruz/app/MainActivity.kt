package com.gruz.app

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import java.text.SimpleDateFormat
import java.util.Locale

class MainActivity : AppCompatActivity() {

    companion object {
        private const val SUPER_ADMIN_EMAIL = "bytovskij02@gmail.com"

        private const val STATUS_NEW = "Новая"
        private const val STATUS_IN_PROGRESS = "В работе"
        private const val STATUS_DONE = "Выполнена"
    }

    private var auth: FirebaseAuth? = null
    private var db: FirebaseFirestore? = null

    private var ordersListener: ListenerRegistration? = null

    private var currentFilter: String = "ALL"
    private var cachedOrders: List<OrderItem> = emptyList()

    private lateinit var rootContainer: FrameLayout
    private lateinit var authScreen: LinearLayout
    private lateinit var drawerLayout: DrawerLayout
    private lateinit var screenTitleText: TextView
    private lateinit var ordersListContainer: LinearLayout

    private lateinit var loginInput: EditText
    private lateinit var passwordInput: EditText
    private lateinit var loginBtn: Button

    private lateinit var drawerEmailText: TextView
    private lateinit var drawerRoleText: TextView
    private lateinit var drawerStatsCard: LinearLayout
    private lateinit var drawerStatsText: TextView
    private lateinit var menuCreateOrderBtn: TextView

    data class OrderItem(
        val id: String,
        val text: String,
        val status: String,
        val createdBy: String,
        val takenBy: String,
        val createdAt: Timestamp?,
        val startedAt: Timestamp?,
        val completedAt: Timestamp?,
        val calculationNote: String
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            auth = FirebaseAuth.getInstance()
            db = FirebaseFirestore.getInstance()
        } catch (e: Exception) {
            showToast("Ошибка Firebase: ${e.localizedMessage ?: "проверь конфиг"}")
        }

        try {
            buildInterface()
            updateScreenState()
        } catch (e: Exception) {
            showToast("Ошибка запуска экрана: ${e.localizedMessage ?: e.javaClass.simpleName}")
        }
    }

    override fun onStart() {
        super.onStart()
        try {
            updateScreenState()
        } catch (e: Exception) {
            showToast("Ошибка обновления: ${e.localizedMessage ?: e.javaClass.simpleName}")
        }
    }

    override fun onStop() {
        super.onStop()
        ordersListener?.remove()
        ordersListener = null
    }

    private fun currentUserEmail(): String {
        return auth?.currentUser?.email?.trim()?.lowercase(Locale.ROOT) ?: ""
    }

    private fun isSuperAdmin(): Boolean {
        return currentUserEmail() == SUPER_ADMIN_EMAIL.lowercase(Locale.ROOT)
    }

    private fun buildInterface() {
        rootContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#121417"))
        }

        authScreen = buildAuthScreen()
        drawerLayout = buildMainDrawerScreen()

        rootContainer.addView(
            authScreen,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        rootContainer.addView(
            drawerLayout,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        setContentView(rootContainer)
    }

    private fun buildAuthScreen(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(24), dp(20), dp(24))
            setBackgroundColor(Color.parseColor("#121417"))

            val card = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(22), dp(26), dp(22), dp(26))
                background = roundedBox("#1C2026", "#2E3540", 16)
            }

            val title = TextView(this@MainActivity).apply {
                text = "gruz-app"
                textSize = 26f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
            }

            val subtitle = TextView(this@MainActivity).apply {
                text = "Вход в аккаунт"
                textSize = 14f
                setTextColor(Color.parseColor("#9AA4B2"))
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, dp(20))
            }

            loginInput = EditText(this@MainActivity).apply {
                hint = "Логин"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                maxLines = 1
                textSize = 15f
                setTextColor(Color.WHITE)
                setHintTextColor(Color.parseColor("#64748B"))
                background = roundedBox("#121417", "#334155", 10)
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }

            passwordInput = EditText(this@MainActivity).apply {
                hint = "Пароль"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                maxLines = 1
                textSize = 15f
                setTextColor(Color.WHITE)
                setHintTextColor(Color.parseColor("#64748B"))
                background = roundedBox("#121417", "#334155", 10)
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }

            loginBtn = Button(this@MainActivity).apply {
                text = "ВОЙТИ"
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = roundedBox("#16A34A", null, 12)
                setPadding(dp(20), dp(13), dp(20), dp(13))
                setOnClickListener {
                    performEmailPasswordLogin()
                }
            }

            card.addView(title)
            card.addView(subtitle)
            card.addView(
                loginInput,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
            )
            card.addView(
                passwordInput,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(18) }
            )
            card.addView(
                loginBtn,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )

            addView(
                card,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
    }

    private fun performEmailPasswordLogin() {
        val firebaseAuth = auth
        if (firebaseAuth == null) {
            showToast("Авторизация не готова")
            return
        }

        val email = loginInput.text.toString().trim()
        val password = passwordInput.text.toString()

        if (TextUtils.isEmpty(email) || TextUtils.isEmpty(password)) {
            showToast("Введи логин и пароль")
            return
        }

        loginBtn.isEnabled = false
        loginBtn.text = "ВХОД..."

        firebaseAuth.signInWithEmailAndPassword(email, password)
            .addOnSuccessListener {
                loginBtn.isEnabled = true
                loginBtn.text = "ВОЙТИ"
                passwordInput.text.clear()
                updateScreenState()
            }
            .addOnFailureListener { e ->
                loginBtn.isEnabled = true
                loginBtn.text = "ВОЙТИ"
                showToast("Ошибка входа: ${e.localizedMessage ?: "проверь логин и пароль"}")
            }
    }

    private fun buildMainDrawerScreen(): DrawerLayout {
        val drawer = DrawerLayout(this).apply {
            setBackgroundColor(Color.parseColor("#121417"))
        }

        val mainContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#121417"))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#181B20"))
            setPadding(dp(12), dp(12), dp(16), dp(12))
        }

        val hamburgerBtn = TextView(this).apply {
            text = "☰"
            textSize = 24f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(4), dp(14), dp(4))
            setOnClickListener {
                drawerLayout.openDrawer(GravityCompat.START)
            }
        }

        screenTitleText = TextView(this).apply {
            text = "Лента заявок"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }

        topBar.addView(hamburgerBtn)
        topBar.addView(
            screenTitleText,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )

        val scrollView = ScrollView(this).apply {
            isFillViewport = true
        }

        ordersListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(28))
        }

        scrollView.addView(
            ordersListContainer,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        mainContent.addView(
            topBar,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        mainContent.addView(
            scrollView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        val drawerMenuScroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#181B20"))
            isFillViewport = true
        }

        val drawerMenu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(24))
        }

        val appHeader = TextView(this).apply {
            text = "gruz-app"
            textSize = 22f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }

        drawerEmailText = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(0, dp(8), 0, dp(2))
        }

        drawerRoleText = TextView(this).apply {
            text = "Роль: СУПЕРАДМИН"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, 0, 0, dp(16))
        }

        drawerStatsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = roundedBox("#222730", "#333B48", 12)
            visibility = View.GONE
        }
        val statsTitle = TextView(this).apply {
            text = "Сводка"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        drawerStatsText = TextView(this).apply {
            text = "Всего: 0 • Новых: 0 • В работе: 0"
            textSize = 12f
            setTextColor(Color.parseColor("#9AA4B2"))
            setPadding(0, dp(4), 0, 0)
        }
        drawerStatsCard.addView(statsTitle)
        drawerStatsCard.addView(drawerStatsText)

        val menuAllOrdersBtn = createDrawerItem("📋  Все заявки") {
            currentFilter = "ALL"
            screenTitleText.text = "Лента заявок"
            renderOrders()
            drawerLayout.closeDrawer(GravityCompat.START)
        }

        val menuMyOrdersBtn = createDrawerItem("🚚  Мои в работе") {
            currentFilter = "MINE"
            screenTitleText.text = "Мои заказы"
            renderOrders()
            drawerLayout.closeDrawer(GravityCompat.START)
        }

        menuCreateOrderBtn = createDrawerItem("➕  Создать заявку") {
            drawerLayout.closeDrawer(GravityCompat.START)
            if (isSuperAdmin()) {
                showCreateOrderDialog()
            } else {
                showToast("Доступно только суперадмину")
            }
        }

        val divider = View(this).apply {
            setBackgroundColor(Color.parseColor("#2B313B"))
        }

        val logoutBtn = Button(this).apply {
            text = "ВЫЙТИ"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FCA5A5"))
            background = roundedBox("#2A1D21", "#5C2B33", 10)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setOnClickListener {
                drawerLayout.closeDrawer(GravityCompat.START)
                signOut()
            }
        }

        drawerMenu.addView(appHeader)
        drawerMenu.addView(drawerEmailText)
        drawerMenu.addView(drawerRoleText)
        drawerMenu.addView(
            drawerStatsCard,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        )
        drawerMenu.addView(menuAllOrdersBtn)
        drawerMenu.addView(menuMyOrdersBtn)
        drawerMenu.addView(menuCreateOrderBtn)
        drawerMenu.addView(
            divider,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(1)
            ).apply {
                topMargin = dp(16)
                bottomMargin = dp(16)
            }
        )
        drawerMenu.addView(
            logoutBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        drawerMenuScroll.addView(
            drawerMenu,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        drawer.addView(
            mainContent,
            DrawerLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        drawer.addView(
            drawerMenuScroll,
            DrawerLayout.LayoutParams(
                dp(290),
                ViewGroup.LayoutParams.MATCH_PARENT,
                GravityCompat.START
            )
        )

        return drawer
    }

    private fun createDrawerItem(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = roundedBox("#222730", "#2F3642", 10)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun signOut() {
        ordersListener?.remove()
        ordersListener = null
        auth?.signOut()
        updateScreenState()
    }

    private fun updateScreenState() {
        val user = auth?.currentUser
        if (user == null) {
            ordersListener?.remove()
            ordersListener = null
            authScreen.visibility = View.VISIBLE
            drawerLayout.visibility = View.GONE
            return
        }

        authScreen.visibility = View.GONE
        drawerLayout.visibility = View.VISIBLE

        refreshSuperAdminUI()
        listenOrdersFeed()
    }

    private fun refreshSuperAdminUI() {
        val email = auth?.currentUser?.email ?: ""
        drawerEmailText.text = email
        val superAdmin = isSuperAdmin()
        drawerRoleText.text = if (superAdmin) "СУПЕРАДМИН" else email
        menuCreateOrderBtn.visibility = if (superAdmin) View.VISIBLE else View.GONE
        drawerStatsCard.visibility = if (superAdmin) View.VISIBLE else View.GONE
        renderOrders()
    }

    private fun listenOrdersFeed() {
        val firestore = db ?: return
        ordersListener?.remove()
        ordersListener = firestore.collection("orders")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    showToast("Ошибка ленты: ${error.localizedMessage ?: "доступ/сеть"}")
                    return@addSnapshotListener
                }

                try {
                    val list = snapshot?.documents?.mapNotNull { doc ->
                        try {
                            OrderItem(
                                id = doc.id,
                                text = doc.get("text")?.toString() ?: "",
                                status = doc.get("status")?.toString() ?: STATUS_NEW,
                                createdBy = doc.get("createdBy")?.toString() ?: "",
                                takenBy = doc.get("takenBy")?.toString() ?: "",
                                createdAt = doc.getTimestamp("createdAt"),
                                startedAt = doc.getTimestamp("startedAt"),
                                completedAt = doc.getTimestamp("completedAt"),
                                calculationNote = doc.get("calculationNote")?.toString() ?: ""
                            )
                        } catch (_: Exception) {
                            null
                        }
                    }?.sortedByDescending { it.createdAt?.toDate()?.time ?: 0L } ?: emptyList()

                    cachedOrders = list
                    updateStats()
                    renderOrders()
                } catch (e: Exception) {
                    showToast("Ошибка разбора заявок: ${e.localizedMessage ?: e.javaClass.simpleName}")
                }
            }
    }

    private fun updateStats() {
        val total = cachedOrders.size
        val freeCount = cachedOrders.count { it.status == STATUS_NEW }
        val inProgressCount = cachedOrders.count { it.status == STATUS_IN_PROGRESS }
        drawerStatsText.text = "Всего: $total • Новых: $freeCount • В работе: $inProgressCount"
    }

    private fun renderOrders() {
        ordersListContainer.removeAllViews()

        val me = currentUserEmail()
        val visibleList = if (currentFilter == "MINE") {
            cachedOrders.filter { it.takenBy.lowercase(Locale.ROOT) == me }
        } else {
            cachedOrders
        }

        if (visibleList.isEmpty()) {
            val emptyCard = TextView(this).apply {
                text = if (currentFilter == "MINE") {
                    "Взятых заявок нет"
                } else {
                    "Заявок пока нет"
                }
                textSize = 14f
                setTextColor(Color.parseColor("#9AA4B2"))
                background = roundedBox("#1C2026", "#2C323B", 12)
                setPadding(dp(16), dp(18), dp(16), dp(18))
            }
            ordersListContainer.addView(
                emptyCard,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
            return
        }

        for (order in visibleList) {
            ordersListContainer.addView(buildOrderCard(order))
        }
    }

    private fun buildOrderCard(order: OrderItem): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBox("#1C2026", "#2E3540", 14)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(12)
            }
        }

        val fmt = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val statusColor = when (order.status) {
            STATUS_NEW -> "#22C55E"
            STATUS_IN_PROGRESS -> "#F59E0B"
            else -> "#94A3B8"
        }

        val statusView = TextView(this).apply {
            text = "● ${order.status}"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(statusColor))
        }

        val timeStr = order.createdAt?.toDate()?.let { fmt.format(it) } ?: ""
        val timeView = TextView(this).apply {
            text = timeStr
            textSize = 12f
            setTextColor(Color.parseColor("#64748B"))
            gravity = Gravity.END
        }

        headerRow.addView(statusView)
        headerRow.addView(
            timeView,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )

        val bodyText = TextView(this).apply {
            text = order.text
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, dp(8), 0, dp(8))
        }

        card.addView(headerRow)
        card.addView(bodyText)

        if (order.takenBy.isNotEmpty()) {
            val executorView = TextView(this).apply {
                text = "Принял: ${order.takenBy}"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#FBBF24"))
                setPadding(0, dp(2), 0, 0)
            }
            card.addView(executorView)
        }

        if (order.startedAt != null) {
            val startView = TextView(this).apply {
                text = "Старт: ${fmt.format(order.startedAt.toDate())}"
                textSize = 12f
                setTextColor(Color.parseColor("#38BDF8"))
                setPadding(0, dp(2), 0, 0)
            }
            card.addView(startView)
        }

        if (order.calculationNote.isNotEmpty()) {
            val calcView = TextView(this).apply {
                text = "Расчёт: ${order.calculationNote}"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#4ADE80"))
                setPadding(0, dp(4), 0, 0)
            }
            card.addView(calcView)
        }

        val isMine = order.takenBy.equals(currentUserEmail(), ignoreCase = true)
        val superAdmin = isSuperAdmin()

        if (order.status == STATUS_NEW) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(12), 0, 0)
            }

            val acceptBtn = Button(this).apply {
                text = "ПРИНЯТЬ"
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = roundedBox("#16A34A", null, 10)
                setPadding(dp(16), dp(11), dp(16), dp(11))
                setOnClickListener {
                    acceptOrderFirstWins(order.id)
                }
            }
            row.addView(
                acceptBtn,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )

            if (superAdmin) {
                row.addView(
                    buildDeleteButton(order),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { leftMargin = dp(8) }
                )
            }

            card.addView(row)
        } else if (order.status == STATUS_IN_PROGRESS && (isMine || superAdmin)) {
            val row1 = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(12), 0, 0)
            }

            if (order.startedAt == null) {
                val startBtn = Button(this).apply {
                    text = "СТАРТ"
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    background = roundedBox("#D97706", null, 10)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    setOnClickListener {
                        startOrderTimer(order.id)
                    }
                }
                row1.addView(
                    startBtn,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                )
            }

            val doneBtn = Button(this).apply {
                text = "ЗАВЕРШИТЬ"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = roundedBox("#2563EB", null, 10)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setOnClickListener {
                    completeOrder(order.id)
                }
            }
            row1.addView(
                doneBtn,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (row1.childCount > 0) leftMargin = dp(8)
                }
            )

            val row2 = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, 0)
            }

            val calcBtn = Button(this).apply {
                text = "РАСЧЁТ"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = roundedBox("#0D9488", null, 10)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setOnClickListener {
                    showCalculationDialog(order)
                }
            }
            row2.addView(
                calcBtn,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )

            if (superAdmin) {
                row2.addView(
                    buildDeleteButton(order),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { leftMargin = dp(8) }
                )
            }

            card.addView(row1)
            card.addView(row2)
        } else if (superAdmin) {
            val adminRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(12), 0, 0)
            }

            val calcBtn = Button(this).apply {
                text = "РАСЧЁТ"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = roundedBox("#0D9488", null, 10)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setOnClickListener {
                    showCalculationDialog(order)
                }
            }
            adminRow.addView(
                calcBtn,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            adminRow.addView(
                buildDeleteButton(order),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { leftMargin = dp(8) }
            )
            card.addView(adminRow)
        }

        return card
    }

    private fun buildDeleteButton(order: OrderItem): Button {
        return Button(this).apply {
            text = "УДАЛИТЬ"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FCA5A5"))
            background = roundedBox("#2B1D21", "#5C2B33", 10)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setOnClickListener {
                confirmDeleteOrder(order)
            }
        }
    }

    private fun showCreateOrderDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(8))
        }

        val input = EditText(this).apply {
            hint = "Маршрут, вес/объём, этаж, детали..."
            minLines = 3
            maxLines = 6
            gravity = Gravity.TOP or Gravity.START
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            background = roundedBox("#1C2026", "#334155", 10)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        container.addView(input)

        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Новая заявка")
            .setView(container)
            .setPositiveButton("ОПУБЛИКОВАТЬ", null)
            .setNegativeButton("Отмена", null)
            .create()

        dialog.setOnShowListener {
            val publishBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            publishBtn.setTextColor(Color.parseColor("#22C55E"))
            publishBtn.setOnClickListener {
                val text = input.text.toString().trim()
                if (TextUtils.isEmpty(text)) {
                    showToast("Введи текст заявки")
                    return@setOnClickListener
                }
                if (!isSuperAdmin()) {
                    showToast("Доступно только суперадмину")
                    dialog.dismiss()
                    return@setOnClickListener
                }
                createOrderInFirestore(text)
                dialog.dismiss()
            }
        }

        dialog.show()
    }

    private fun showCalculationDialog(order: OrderItem) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(8))
        }

        val input = EditText(this).apply {
            hint = "Часы, ставка, сумма..."
            setText(order.calculationNote)
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            background = roundedBox("#1C2026", "#334155", 10)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        container.addView(input)

        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Расчёт")
            .setView(container)
            .setPositiveButton("СОХРАНИТЬ") { _, _ ->
                saveCalculation(order.id, input.text.toString().trim())
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun createOrderInFirestore(orderText: String) {
        val firestore = db ?: return
        val email = auth?.currentUser?.email ?: return
        val data = hashMapOf(
            "text" to orderText,
            "status" to STATUS_NEW,
            "createdBy" to email,
            "takenBy" to "",
            "createdAt" to Timestamp.now(),
            "startedAt" to null,
            "completedAt" to null,
            "calculationNote" to ""
        )

        firestore.collection("orders")
            .add(data)
            .addOnSuccessListener {
                showToast("Заявка добавлена")
            }
            .addOnFailureListener { e ->
                showToast("Ошибка создания: ${e.localizedMessage ?: "сбой"}")
            }
    }

    private fun acceptOrderFirstWins(orderId: String) {
        val firestore = db ?: return
        val myEmail = auth?.currentUser?.email ?: return
        val docRef = firestore.collection("orders").document(orderId)

        firestore.runTransaction { transaction ->
            val snapshot = transaction.get(docRef)
            val currentStatus = snapshot.getString("status") ?: STATUS_NEW
            val alreadyTakenBy = snapshot.getString("takenBy") ?: ""

            if (currentStatus != STATUS_NEW || alreadyTakenBy.isNotEmpty()) {
                throw IllegalStateException("ALREADY_TAKEN")
            }

            transaction.update(
                docRef,
                mapOf(
                    "status" to STATUS_IN_PROGRESS,
                    "takenBy" to myEmail,
                    "takenAt" to Timestamp.now()
                )
            )
            null
        }.addOnSuccessListener {
            showToast("Заявка в работе")
        }.addOnFailureListener { e ->
            if (e.message?.contains("ALREADY_TAKEN") == true) {
                showToast("Заявку уже забрали")
            } else {
                showToast("Ошибка принятия: ${e.localizedMessage ?: "сбой"}")
            }
        }
    }

    private fun startOrderTimer(orderId: String) {
        val firestore = db ?: return
        firestore.collection("orders").document(orderId)
            .update("startedAt", Timestamp.now())
            .addOnSuccessListener {
                showToast("Старт зафиксирован")
            }
            .addOnFailureListener { e ->
                showToast("Ошибка старта: ${e.localizedMessage ?: "сбой"}")
            }
    }

    private fun completeOrder(orderId: String) {
        val firestore = db ?: return
        firestore.collection("orders").document(orderId)
            .update(
                mapOf(
                    "status" to STATUS_DONE,
                    "completedAt" to Timestamp.now()
                )
            )
            .addOnSuccessListener {
                showToast("Заявка завершена")
            }
            .addOnFailureListener { e ->
                showToast("Ошибка завершения: ${e.localizedMessage ?: "сбой"}")
            }
    }

    private fun saveCalculation(orderId: String, calcText: String) {
        val firestore = db ?: return
        firestore.collection("orders").document(orderId)
            .update("calculationNote", calcText)
            .addOnSuccessListener {
                showToast("Расчёт сохранён")
            }
            .addOnFailureListener { e ->
                showToast("Ошибка расчёта: ${e.localizedMessage ?: "сбой"}")
            }
    }

    private fun confirmDeleteOrder(order: OrderItem) {
        val firestore = db ?: return
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Удалить заявку?")
            .setMessage(order.text)
            .setPositiveButton("Удалить") { _, _ ->
                firestore.collection("orders").document(order.id)
                    .delete()
                    .addOnSuccessListener {
                        showToast("Заявка удалена")
                    }
                    .addOnFailureListener { e ->
                        showToast("Ошибка удаления: ${e.localizedMessage ?: "сбой"}")
                    }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun roundedBox(fillHex: String, strokeHex: String?, radiusDp: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(fillHex))
            if (strokeHex != null) {
                setStroke(dp(1), Color.parseColor(strokeHex))
            }
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    private fun showToast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
