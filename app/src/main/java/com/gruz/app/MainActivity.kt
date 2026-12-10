package com.gruz.app

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import java.text.SimpleDateFormat
import java.util.Locale

class MainActivity : AppCompatActivity() {

    companion object {
        private const val SUPER_ADMIN_EMAIL = "bytovskij02@gmail.com"

        private const val STATUS_NEW = "Новая"
        private const val STATUS_IN_PROGRESS = "В работе"
        private const val STATUS_DONE = "Выполнена"
    }

    private lateinit var auth: FirebaseAuth
    private lateinit var db: FirebaseFirestore
    private lateinit var googleSignInClient: GoogleSignInClient

    private var ordersListener: ListenerRegistration? = null

    private var currentFilter: String = "ALL" // "ALL" или "MINE"
    private var cachedOrders: List<OrderItem> = emptyList()

    // UI элементы
    private lateinit var rootContainer: FrameLayout
    private lateinit var authScreen: LinearLayout
    private lateinit var drawerLayout: DrawerLayout
    private lateinit var screenTitleText: TextView
    private lateinit var ordersListContainer: LinearLayout

    // Элементы бокового меню (шторки)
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
        val createdByRole: String,
        val takenBy: String,
        val createdAt: Timestamp?
    )

    private val googleSignInLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
        try {
            val account = task.getResult(ApiException::class.java)
            val idToken = account.idToken
            if (idToken != null) {
                firebaseAuthWithGoogle(idToken)
            } else {
                showToast("Не удалось получить токен Google")
            }
        } catch (e: ApiException) {
            showToast("Ошибка входа Google: ${e.statusCode}")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        auth = FirebaseAuth.getInstance()
        db = FirebaseFirestore.getInstance()

        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestIdToken(getString(R.string.default_web_client_id))
            .requestEmail()
            .build()
        googleSignInClient = GoogleSignIn.getClient(this, gso)

        buildInterface()
        updateScreenState()
    }

    override fun onStart() {
        super.onStart()
        updateScreenState()
    }

    override fun onStop() {
        super.onStop()
        ordersListener?.remove()
    }

    private fun currentUserEmail(): String {
        return auth.currentUser?.email?.trim()?.lowercase(Locale.ROOT) ?: ""
    }

    private fun isSuperAdmin(): Boolean {
        return currentUserEmail() == SUPER_ADMIN_EMAIL.lowercase(Locale.ROOT)
    }

    private fun roleLabel(): String {
        return if (isSuperAdmin()) "СУПЕРАДМИНИСТРАТОР" else "ИСПОЛНИТЕЛЬ"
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
            setPadding(dp(24), dp(24), dp(24), dp(24))
            setBackgroundColor(Color.parseColor("#121417"))

            val card = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(24), dp(32), dp(24), dp(32))
                background = roundedBox("#1C2026", "#2E343D", 16)
            }

            val title = TextView(this@MainActivity).apply {
                text = "gruz-app"
                textSize = 26f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
            }

            val subtitle = TextView(this@MainActivity).apply {
                text = "Рабочая лента заявок и распределение заказов"
                textSize = 14f
                setTextColor(Color.parseColor("#9AA4B2"))
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, dp(24))
            }

            val signInBtn = Button(this@MainActivity).apply {
                text = "ВОЙТИ ЧЕРЕЗ GOOGLE"
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = roundedBox("#16A34A", null, 12)
                setPadding(dp(24), dp(14), dp(24), dp(14))
                setOnClickListener {
                    googleSignInLauncher.launch(googleSignInClient.signInIntent)
                }
            }

            card.addView(title)
            card.addView(subtitle)
            card.addView(
                signInBtn,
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

    private fun buildMainDrawerScreen(): DrawerLayout {
        val drawer = DrawerLayout(this).apply {
            setBackgroundColor(Color.parseColor("#121417"))
        }

        // 1. Основной экран: чистая лента заявок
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

        // 2. Выдвижная шторка меню (слева)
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
            text = "Сводка по базе"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        drawerStatsText = TextView(this).apply {
            text = "Всего: 0 • Свободно: 0 • В работе: 0"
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
                showToast("Создавать заявки может только суперадмин")
            }
        }

        val divider = View(this).apply {
            setBackgroundColor(Color.parseColor("#2B313B"))
        }

        val logoutBtn = Button(this).apply {
            text = "ВЫЙТИ ИЗ АККАУНТА"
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

    private fun firebaseAuthWithGoogle(idToken: String) {
        val credential = GoogleAuthProvider.getCredential(idToken, null)
        auth.signInWithCredential(credential)
            .addOnSuccessListener {
                updateScreenState()
            }
            .addOnFailureListener { e ->
                showToast("Ошибка авторизации: ${e.localizedMessage}")
            }
    }

    private fun signOut() {
        ordersListener?.remove()
        auth.signOut()
        googleSignInClient.signOut().addOnCompleteListener {
            updateScreenState()
        }
    }

    private fun updateScreenState() {
        val user = auth.currentUser
        if (user == null) {
            ordersListener?.remove()
            authScreen.visibility = View.VISIBLE
            drawerLayout.visibility = View.GONE
            return
        }

        authScreen.visibility = View.GONE
        drawerLayout.visibility = View.VISIBLE

        refreshRoleUI()
        listenOrdersFeed()
    }

    private fun refreshRoleUI() {
        val email = auth.currentUser?.email ?: "Неизвестно"
        drawerEmailText.text = "Аккаунт: $email"
        drawerRoleText.text = "Роль: ${roleLabel()}"

        // Создание заявок и сводка — только для суперадмина
        menuCreateOrderBtn.visibility = if (isSuperAdmin()) View.VISIBLE else View.GONE
        drawerStatsCard.visibility = if (isSuperAdmin()) View.VISIBLE else View.GONE

        renderOrders()
    }

    private fun listenOrdersFeed() {
        ordersListener?.remove()
        ordersListener = db.collection("orders")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    showToast("Ошибка ленты: ${error.localizedMessage}")
                    return@addSnapshotListener
                }

                val list = snapshot?.documents?.map { doc ->
                    OrderItem(
                        id = doc.id,
                        text = doc.getString("text") ?: "",
                        status = doc.getString("status") ?: STATUS_NEW,
                        createdBy = doc.getString("createdBy") ?: "",
                        createdByRole = doc.getString("createdByRole") ?: "",
                        takenBy = doc.getString("takenBy") ?: "",
                        createdAt = doc.getTimestamp("createdAt")
                    )
                } ?: emptyList()

                cachedOrders = list
                updateStats()
                renderOrders()
            }
    }

    private fun updateStats() {
        val total = cachedOrders.size
        val freeCount = cachedOrders.count { it.status == STATUS_NEW }
        val inProgressCount = cachedOrders.count { it.status == STATUS_IN_PROGRESS }
        drawerStatsText.text = "Всего: $total • Свободно: $freeCount • В работе: $inProgressCount"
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
                    "У тебя пока нет взятых заявок"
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

        val timeStr = order.createdAt?.toDate()?.let {
            SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(it)
        } ?: ""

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

        val creatorLabel = if (order.createdByRole.isNotEmpty()) {
            "Создал: ${order.createdBy} [${order.createdByRole}]"
        } else {
            "Создал: ${order.createdBy}"
        }
        val creatorView = TextView(this).apply {
            text = creatorLabel
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
        }

        card.addView(headerRow)
        card.addView(bodyText)
        card.addView(creatorView)

        if (order.takenBy.isNotEmpty()) {
            val executorView = TextView(this).apply {
                text = "Принял: ${order.takenBy}"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#FBBF24"))
                setPadding(0, dp(4), 0, 0)
            }
            card.addView(executorView)
        }

        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }

        // Кнопка ПРИНЯТЬ (только для свободных заявок; кто первый — того заказ)
        if (order.status == STATUS_NEW) {
            val acceptBtn = Button(this).apply {
                text = "ПРИНЯТЬ"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = roundedBox("#16A34A", null, 10)
                setPadding(dp(16), dp(10), dp(16), dp(10))
                setOnClickListener {
                    acceptOrderFirstWins(order.id)
                }
            }
            actionsRow.addView(
                acceptBtn,
                LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f
                )
            )
        }

        // Кнопка ЗАВЕРШИТЬ (если заказ в работе и его ведёт текущий пользователь или суперадмин)
        val isMine = order.takenBy.equals(currentUserEmail(), ignoreCase = true)
        if (order.status == STATUS_IN_PROGRESS && (isMine || isSuperAdmin())) {
            val doneBtn = Button(this).apply {
                text = "ЗАВЕРШИТЬ"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = roundedBox("#2563EB", null, 10)
                setPadding(dp(16), dp(10), dp(16), dp(10))
                setOnClickListener {
                    completeOrder(order.id)
                }
            }
            actionsRow.addView(
                doneBtn,
                LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f
                )
            )
        }

        // Кнопка УДАЛИТЬ (только для суперадмина)
        if (isSuperAdmin()) {
            val deleteBtn = Button(this).apply {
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
            val params = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                if (actionsRow.childCount > 0) {
                    leftMargin = dp(8)
                }
            }
            actionsRow.addView(deleteBtn, params)
        }

        if (actionsRow.childCount > 0) {
            card.addView(actionsRow)
        }

        return card
    }

    private fun showCreateOrderDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(8))
        }

        val input = EditText(this).apply {
            hint = "Откуда -> куда, вес/объём, этаж, детали..."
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
                    showToast("Создавать заявки может только суперадмин")
                    dialog.dismiss()
                    return@setOnClickListener
                }
                createOrderInFirestore(text)
                dialog.dismiss()
            }
        }

        dialog.show()
    }

    private fun createOrderInFirestore(orderText: String) {
        val email = auth.currentUser?.email ?: return
        val data = hashMapOf(
            "text" to orderText,
            "status" to STATUS_NEW,
            "createdBy" to email,
            "createdByRole" to roleLabel(),
            "takenBy" to "",
            "createdAt" to Timestamp.now()
        )

        db.collection("orders")
            .add(data)
            .addOnSuccessListener {
                showToast("Заявка добавлена в ленту")
            }
            .addOnFailureListener { e ->
                showToast("Ошибка создания: ${e.localizedMessage}")
            }
    }

    private fun acceptOrderFirstWins(orderId: String) {
        val myEmail = auth.currentUser?.email ?: return
        val docRef = db.collection("orders").document(orderId)

        db.runTransaction { transaction ->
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
            showToast("Заявка закреплена за тобой")
        }.addOnFailureListener { e ->
            if (e.message?.contains("ALREADY_TAKEN") == true) {
                showToast("Не успел — заявку уже забрал другой")
            } else {
                showToast("Ошибка принятия: ${e.localizedMessage}")
            }
        }
    }

    private fun completeOrder(orderId: String) {
        db.collection("orders").document(orderId)
            .update(
                mapOf(
                    "status" to STATUS_DONE,
                    "completedAt" to Timestamp.now()
                )
            )
            .addOnSuccessListener {
                showToast("Заявка закрыта")
            }
            .addOnFailureListener { e ->
                showToast("Ошибка завершения: ${e.localizedMessage}")
            }
    }

    private fun confirmDeleteOrder(order: OrderItem) {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Удалить заявку?")
            .setMessage(order.text)
            .setPositiveButton("Удалить") { _, _ ->
                db.collection("orders").document(order.id)
                    .delete()
                    .addOnSuccessListener {
                        showToast("Заявка удалена")
                    }
                    .addOnFailureListener { e ->
                        showToast("Ошибка удаления: ${e.localizedMessage}")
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
