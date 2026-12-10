package com.gruz.app

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.ktx.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.ktx.firestore
import com.google.firebase.ktx.Firebase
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
    val passwordHint: String = ""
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

    private lateinit var auth: FirebaseAuth
    private lateinit var db: FirebaseFirestore

    private lateinit var rootLayout: LinearLayout
    private lateinit var ordersListLayout: LinearLayout
    private lateinit var screenTitleView: TextView
    private var addOrderTopBtn: Button? = null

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
            setBackgroundColor(Color.parseColor("#111317"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }
        setContentView(rootLayout)
    }

    private fun rebuildUi() {
        rootLayout.removeAllViews()
        removeAllListeners()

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
            if (isCurrentUserAdmin) {
                listenWorkers()
            }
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
                            screenTitleView.text = "Общая лента"
                        }
                    }
                    if (isCurrentUserAdmin && workersSub == null) {
                        listenWorkers()
                    } else if (!isCurrentUserAdmin) {
                        workersSub?.remove()
                        workersSub = null
                        workersMap = emptyMap()
                    }
                    if (isSuperAdmin && poolSub == null) {
                        listenPoolAccounts()
                    } else if (!isSuperAdmin) {
                        poolSub?.remove()
                        poolSub = null
                        poolAccounts = emptyList()
                    }
                    addOrderTopBtn?.visibility = if (isCurrentUserAdmin) View.VISIBLE else View.GONE
                    renderOrdersList()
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
            background = makeCardBg("#1B1F27", "#2B313E")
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
            setTextColor(Color.parseColor("#A0A8B8"))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(18))
        }

        var emailField = EditText(this)
        emailField.hint = "Логин (email)"
        emailField.inputType = InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        emailField.applyDarkStyle()

        var passField = EditText(this)
        passField.hint = "Пароль"
        passField.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        passField.applyDarkStyle()
        passField.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) }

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

    // ---------------- ГЛАВНЫЙ ЭКРАН И МЕНЮ ----------------

    private fun showMainScreen(userEmail: String) {
        val headerBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setBackgroundColor(Color.parseColor("#181C24"))
        }

        val burgerBtn = Button(this).apply {
            text = "≡"
            textSize = 18f
            setTextColor(Color.WHITE)
            background = makeBtnBg("#262C38")
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(40))
            setOnClickListener { openDrawerMenu(userEmail) }
        }

        screenTitleView = TextView(this).apply {
            text = "Общая лента"
            textSize = 18f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
            }
        }

        val addOrderBtn = Button(this).apply {
            text = "+ Заявка"
            setTextColor(Color.WHITE)
            setTypeface(Typeface.DEFAULT_BOLD)
            background = makeBtnBg("#2563EB")
            setPadding(dp(12), 0, dp(12), 0)
            visibility = if (isCurrentUserAdmin) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40))
            setOnClickListener { openCreateOrderModal() }
        }
        addOrderTopBtn = addOrderBtn

        headerBar.addView(burgerBtn)
        headerBar.addView(screenTitleView)
        headerBar.addView(addOrderBtn)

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
        rootLayout.addView(headerBar)
        rootLayout.addView(scrollView)
    }

    private fun openDrawerMenu(userEmail: String) {
        val roleLabel = when {
            isSuperAdmin -> "Суперадмин"
            isCurrentUserAdmin -> "Администратор"
            else -> "Работник"
        }
        val totalOrders = ordersCache.size
        val myAdminCount = ordersCache.count { order -> order.adminEmail.equals(userEmail, ignoreCase = true) }
        val activeCount = ordersCache.count { order -> order.status == "IN_PROGRESS" }

        val menuBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(12))
            setBackgroundColor(Color.parseColor("#181C24"))
        }

        val profileInfo = TextView(this).apply {
            text = if (isCurrentUserAdmin) {
                "Профиль: $userEmail ($roleLabel)\nВсего в ленте: $totalOrders • Моих (админ): $myAdminCount • В работе: $activeCount"
            } else {
                "Профиль: $userEmail ($roleLabel)\nВсего в ленте: $totalOrders • В работе: $activeCount"
            }
            setTextColor(Color.parseColor("#D6DCE8"))
            textSize = 13f
            setPadding(0, 0, 0, dp(14))
        }

        val allFeedBtn = Button(this).apply {
            text = "Общая лента"
            setTextColor(Color.WHITE)
            background = makeBtnBg("#262C38")
        }

        val myAdminBtn = Button(this).apply {
            text = "Мои заказы (админ)"
            setTextColor(Color.WHITE)
            background = makeBtnBg("#1E3A8A")
            visibility = if (isCurrentUserAdmin) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }

        val myActiveBtn = Button(this).apply {
            text = "Мои в работе"
            setTextColor(Color.WHITE)
            background = makeBtnBg("#262C38")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }

        val addUserBtn = Button(this).apply {
            text = "Добавить пользователя"
            setTextColor(Color.WHITE)
            background = makeBtnBg("#0F766E")
            visibility = if (isSuperAdmin) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }

        val workersListBtn = Button(this).apply {
            text = "Список пользователей (ТПА / Метро)"
            setTextColor(Color.WHITE)
            background = makeBtnBg("#262C38")
            visibility = if (isSuperAdmin) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }

        val createBtn = Button(this).apply {
            text = "+ Создать заявку"
            setTextColor(Color.WHITE)
            background = makeBtnBg("#2563EB")
            visibility = if (isCurrentUserAdmin) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }

        val logoutBtn = Button(this).apply {
            text = "ВЫЙТИ"
            setTextColor(Color.WHITE)
            background = makeBtnBg("#7F1D1D")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }

        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setView(menuBox)
            .create()

        allFeedBtn.setOnClickListener {
            activeTab = "ALL"
            screenTitleView.text = "Общая лента"
            renderOrdersList()
            dialog.dismiss()
        }

        myAdminBtn.setOnClickListener {
            if (!isCurrentUserAdmin) {
                showToast("Недостаточно прав")
                return@setOnClickListener
            }
            activeTab = "MY_ADMIN"
            screenTitleView.text = "Мои заказы (админ)"
            renderOrdersList()
            dialog.dismiss()
        }

        myActiveBtn.setOnClickListener {
            activeTab = "MY_ACTIVE"
            screenTitleView.text = "Мои в работе"
            renderOrdersList()
            dialog.dismiss()
        }

        addUserBtn.setOnClickListener {
            dialog.dismiss()
            if (!isSuperAdmin) {
                showToast("Только для суперадмина")
                return@setOnClickListener
            }
            openAssignFreeAccountModal()
        }

        workersListBtn.setOnClickListener {
            dialog.dismiss()
            if (!isSuperAdmin) {
                showToast("Только для суперадмина")
                return@setOnClickListener
            }
            openWorkersModal()
        }

        createBtn.setOnClickListener {
            dialog.dismiss()
            if (!isCurrentUserAdmin) {
                showToast("Только для админа")
                return@setOnClickListener
            }
            openCreateOrderModal()
        }

        logoutBtn.setOnClickListener {
            dialog.dismiss()
            auth.signOut()
            rebuildUi()
        }

        menuBox.addView(profileInfo)
        menuBox.addView(allFeedBtn)
        menuBox.addView(myAdminBtn)
        menuBox.addView(myActiveBtn)
        menuBox.addView(addUserBtn)
        menuBox.addView(workersListBtn)
        menuBox.addView(createBtn)
        menuBox.addView(logoutBtn)
        dialog.show()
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
                            password = doc.getString("password").orEmpty().trim(),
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
        if (!isCurrentUserAdmin) return
        workersSub = db.collection("workers")
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    return@addSnapshotListener
                }
                val nextMap = mutableMapOf<String, WorkerContact>()
                for (doc in snap?.documents.orEmpty()) {
                    try {
                        val rawLogin = (doc.getString("login") ?: doc.id).trim()
                        val key = rawLogin.lowercase(Locale.getDefault())
                        if (key.isNotEmpty()) {
                            nextMap[key] = WorkerContact(
                                login = rawLogin,
                                tpaLabel = doc.getString("tpaLabel").orEmpty().trim(),
                                telegram = doc.getString("telegram").orEmpty().trim(),
                                phone = doc.getString("phone").orEmpty().trim(),
                                metro = doc.getString("metro").orEmpty().trim(),
                                passwordHint = if (isSuperAdmin) doc.getString("passwordHint").orEmpty().trim() else ""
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

        var accountSpinner = Spinner(this)
        accountSpinner.adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, labels)
        accountSpinner.setBackgroundColor(Color.parseColor("#262C38"))

        var tpaInput = EditText(this)
        tpaInput.hint = "ТПА (например, 30 ТПА, необязательно)"
        tpaInput.applyDarkStyle()
        tpaInput.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) }

        var tgInput = EditText(this)
        tgInput.hint = "Telegram (ссылка https://t.me/... или @username)"
        tgInput.applyDarkStyle()
        tgInput.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) }

        var phoneInput = EditText(this)
        phoneInput.hint = "Номер телефона"
        phoneInput.inputType = InputType.TYPE_CLASS_PHONE
        phoneInput.applyDarkStyle()
        phoneInput.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) }

        var metroInput = EditText(this)
        metroInput.hint = "Ближайшая станция метро"
        metroInput.applyDarkStyle()
        metroInput.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) }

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
                    "passwordHint" to chosen.password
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
            var emptyTv = TextView(this)
            emptyTv.text = "Пока нет добавленных пользователей. Нажми кнопку выше, чтобы выбрать логин и вбить ТГ, телефон и метро."
            emptyTv.setTextColor(Color.parseColor("#A0A8B8"))
            emptyTv.setPadding(0, dp(12), 0, 0)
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
                var tv1 = TextView(this)
                tv1.text = "Логин: ${w.login}$tpaPart"
                tv1.setTextColor(Color.WHITE)
                tv1.setTypeface(Typeface.DEFAULT_BOLD)
                tv1.textSize = 14f

                var tv2 = TextView(this)
                val tgDisplay = w.telegram.ifBlank { "—" }
                val phoneDisplay = w.phone.ifBlank { "—" }
                val metroDisplay = w.metro.ifBlank { "—" }
                tv2.text = buildString {
                    if (w.passwordHint.isNotBlank()) appendLine("Пароль: ${w.passwordHint}")
                    appendLine("Telegram: $tgDisplay")
                    appendLine("Тел: $phoneDisplay")
                    append("Метро: $metroDisplay")
                }
                tv2.setTextColor(Color.parseColor("#CBD5E1"))
                tv2.textSize = 13f
                tv2.setPadding(0, dp(4), 0, 0)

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

        var tpaInput = EditText(this)
        tpaInput.hint = "ТПА (необязательно)"
        tpaInput.setText(existing.tpaLabel)
        tpaInput.applyDarkStyle()

        var tgInput = EditText(this)
        tgInput.hint = "Telegram (ссылка или @username)"
        tgInput.setText(existing.telegram)
        tgInput.applyDarkStyle()
        tgInput.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) }

        var phoneInput = EditText(this)
        phoneInput.hint = "Номер телефона"
        phoneInput.setText(existing.phone)
        phoneInput.inputType = InputType.TYPE_CLASS_PHONE
        phoneInput.applyDarkStyle()
        phoneInput.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) }

        var metroInput = EditText(this)
        metroInput.hint = "Ближайшая станция метро"
        metroInput.setText(existing.metro)
        metroInput.applyDarkStyle()
        metroInput.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) }

        form.addView(loginInfo)
        form.addView(tpaInput)
        form.addView(tgInput)
        form.addView(phoneInput)
        form.addView(metroInput)
        scroll.addView(form)

        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Изменить данные пользователя")
            .setView(scroll)
            .setPositiveButton("Сохранить") { _, _ ->
                val docId = makeSafeDocId(existing.login.lowercase(Locale.getDefault()))
                val payload = hashMapOf<String, Any>(
                    "login" to existing.login,
                    "tpaLabel" to tpaInput.text.toString().trim(),
                    "telegram" to tgInput.text.toString().trim(),
                    "phone" to phoneInput.text.toString().trim(),
                    "metro" to metroInput.text.toString().trim(),
                    "passwordHint" to existing.passwordHint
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

        var titleInput = EditText(this)
        titleInput.hint = "Описание заказа (адрес, этажи, вес...)"
        titleInput.applyDarkStyle()

        val modeLabel = TextView(this).apply {
            text = "Режим оплаты:"
            setTextColor(Color.parseColor("#B8C0D0"))
            setPadding(0, dp(10), 0, dp(4))
        }

        val modes = listOf("Почасовка", "Ставка")
        var modeSpinner = Spinner(this)
        modeSpinner.adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, modes)
        modeSpinner.setBackgroundColor(Color.parseColor("#262C38"))

        var countInput = EditText(this)
        countInput.hint = "Нужно человек N (например, 2, 3, 5...)"
        countInput.setText("3")
        countInput.inputType = InputType.TYPE_CLASS_NUMBER
        countInput.applyDarkStyle()
        countInput.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) }

        val hourlyBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        var clientRateInput = EditText(this)
        clientRateInput.hint = "Ставка клиента за час"
        clientRateInput.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        clientRateInput.applyDarkStyle()

        var workerRateInput = EditText(this)
        workerRateInput.hint = "Ставка грузчика за час"
        workerRateInput.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        workerRateInput.applyDarkStyle()
        workerRateInput.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) }

        hourlyBox.addView(clientRateInput)
        hourlyBox.addView(workerRateInput)

        var fixedCashInput = EditText(this)
        fixedCashInput.hint = "Касса за заказ"
        fixedCashInput.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        fixedCashInput.applyDarkStyle()
        fixedCashInput.visibility = View.GONE
        fixedCashInput.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) }

        var cardInput = EditText(this)
        cardInput.hint = "Карта для этого заказа"
        cardInput.inputType = InputType.TYPE_CLASS_TEXT
        cardInput.applyDarkStyle()
        cardInput.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) }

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
                    val cRate = clientRateInput.text.toString().trim().toDoubleOrNull() ?: 0.0
                    val wRate = workerRateInput.text.toString().trim().toDoubleOrNull() ?: 0.0
                    docData["clientRatePerHour"] = cRate
                    docData["workerRatePerHour"] = wRate
                    docData["fixedCash"] = 0.0
                } else {
                    val cashVal = fixedCashInput.text.toString().trim().toDoubleOrNull() ?: 0.0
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
                ordersCache = docs.mapNotNull { doc ->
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
            var emptyCard = TextView(this)
            emptyCard.text = "Заявок пока нет"
            emptyCard.textSize = 15f
            emptyCard.setTextColor(Color.parseColor("#9BA3B4"))
            emptyCard.setPadding(dp(16), dp(16), dp(16), dp(16))
            emptyCard.background = makeCardBg("#181C24", "#272D3A")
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
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(14))
            background = makeCardBg("#181C24", "#2B3240")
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

        var statusTv = TextView(this)
        val modeName = if (order.orderType == "HOURLY") "Почасовка" else "Ставка"
        statusTv.text = "$statusTextStr  ($modeName, мест: ${order.acceptedUsers.size}/${order.workersCount})"
        statusTv.textSize = 13f
        statusTv.setTypeface(Typeface.DEFAULT_BOLD)
        statusTv.setTextColor(statusClr)
        statusTv.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)

        var dateTv = TextView(this)
        dateTv.text = if (order.createdAt > 0L) formatDateShort(order.createdAt) else ""
        dateTv.textSize = 12f
        dateTv.setTextColor(Color.parseColor("#8D96A8"))

        topLine.addView(statusTv)
        topLine.addView(dateTv)

        var titleTv = TextView(this)
        titleTv.text = order.title
        titleTv.textSize = 16f
        titleTv.setTypeface(Typeface.DEFAULT_BOLD)
        titleTv.setTextColor(Color.WHITE)
        titleTv.setPadding(0, dp(6), 0, dp(4))

        var adminTv = TextView(this)
        adminTv.visibility = if (order.adminEmail.isBlank()) View.GONE else View.VISIBLE
        adminTv.text = "Админ: ${order.adminEmail}"
        adminTv.textSize = 12f
        adminTv.setTextColor(Color.parseColor("#94A3B8"))
        adminTv.setPadding(0, 0, 0, dp(4))

        val logList = if (order.acceptLogs.isNotEmpty()) order.acceptLogs else order.acceptedUsers
        var acceptedTv = TextView(this)
        acceptedTv.visibility = if (logList.isEmpty()) View.GONE else View.VISIBLE
        acceptedTv.text = "Приняли (${order.acceptedUsers.size}/${order.workersCount}): ${logList.joinToString(", ")}"
        acceptedTv.textSize = 12f
        acceptedTv.setTextColor(Color.parseColor("#F59E0B"))
        acceptedTv.setPadding(0, 0, 0, dp(6))

        card.addView(topLine)
        card.addView(titleTv)
        card.addView(adminTv)
        card.addView(acceptedTv)

        if (showContactsInCard && order.acceptedUsers.isNotEmpty()) {
            val contactsBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = makeCardBg("#151922", "#334155")
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }

            var boxHeader = TextView(this)
            boxHeader.text = "Приняли заказ (ТПА, ссылка, тел, метро):"
            boxHeader.textSize = 12f
            boxHeader.setTypeface(Typeface.DEFAULT_BOLD)
            boxHeader.setTextColor(Color.parseColor("#93C5FD"))
            boxHeader.setPadding(0, 0, 0, dp(4))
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

                var loginLine = TextView(this)
                loginLine.text = "• $tpaHeader"
                loginLine.textSize = 13f
                loginLine.setTypeface(Typeface.DEFAULT_BOLD)
                loginLine.setTextColor(Color.WHITE)

                var linkLine = TextView(this)
                linkLine.text = "   Ссылка: $linkStr"
                linkLine.textSize = 12f
                linkLine.setTextColor(Color.parseColor("#CBD5E1"))

                var phoneLine = TextView(this)
                phoneLine.text = if (phoneStr.isBlank()) "   Тел: —" else "   Тел: $phoneStr (нажми для звонка)"
                phoneLine.textSize = 12f
                phoneLine.setTextColor(if (phoneStr.isBlank()) Color.parseColor("#94A3B8") else Color.parseColor("#34D399"))
                if (phoneStr.isNotBlank()) {
                    phoneLine.setOnClickListener {
                        val callIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phoneStr"))
                        startActivity(callIntent)
                    }
                }

                var metroLine = TextView(this)
                metroLine.text = "   Метро: $metroStr"
                metroLine.textSize = 12f
                metroLine.setTextColor(Color.parseColor("#FBBF24"))

                itemBlock.addView(loginLine)
                itemBlock.addView(linkLine)
                itemBlock.addView(phoneLine)
                itemBlock.addView(metroLine)
                contactsBox.addView(itemBlock)
            }

            card.addView(contactsBox)
        }

        val calcBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = makeCardBg("#12151C", "#232936")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2); bottomMargin = dp(8) }
        }

        var calcTv = TextView(this)
        calcTv.textSize = 14f
        calcTv.setTextColor(Color.parseColor("#E5E9F0"))
        calcTv.setLineSpacing(dp(3).toFloat(), 1f)

        var cardTv = TextView(this)
        val cardValue = order.cardNumber.ifBlank { "не указана" }
        cardTv.text = "Карта: $cardValue"
        cardTv.textSize = 13f
        cardTv.setTypeface(Typeface.DEFAULT_BOLD)
        cardTv.setTextColor(Color.parseColor("#93C5FD"))
        cardTv.setPadding(0, dp(6), 0, 0)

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
                var closedLabel = TextView(this)
                closedLabel.text = "Набор закрыт (${order.acceptedUsers.size}/${order.workersCount})"
                closedLabel.textSize = 12f
                closedLabel.setTypeface(Typeface.DEFAULT_BOLD)
                closedLabel.setTextColor(Color.parseColor("#9BA3B4"))
                closedLabel.gravity = Gravity.CENTER_VERTICAL
                closedLabel.layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                    marginEnd = dp(6)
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

        val cardText = order.cardNumber.ifBlank { "не указана" }
        val adminText = order.adminEmail.ifBlank { "не указан" }

        val body = if (order.orderType == "FIXED") {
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

        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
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
