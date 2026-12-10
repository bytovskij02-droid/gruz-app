package com.gruz.app

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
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
import kotlin.math.ceil
import kotlin.math.roundToLong

data class OrderItem(
    val id: String = "",
    val title: String = "",
    val orderType: String = "HOURLY", // "HOURLY" | "FIXED"
    val status: String = "NEW", // "NEW" | "IN_PROGRESS" | "DONE"
    val workersCount: Int = 2,
    val clientRatePerHour: Double = 0.0,
    val workerRatePerHour: Double = 0.0,
    val fixedCash: Double = 0.0,
    val cardNumber: String = "",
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

    private lateinit var rootContainer: LinearLayout
    private lateinit var ordersContainer: LinearLayout
    private lateinit var headerTitleText: TextView

    private var ordersListener: ListenerRegistration? = null
    private var allOrders: List<OrderItem> = emptyList()
    private var filterMode: String = "ALL" // "ALL" | "MY_ACTIVE"

    private val timerHandler = Handler(Looper.getMainLooper())
    private val timerRunnable = object : Runnable {
        override fun run() {
            renderOrders()
            timerHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        auth = Firebase.auth
        db = Firebase.firestore

        buildBaseScreen()
        refreshScreen()
    }

    override fun onStart() {
        super.onStart()
        timerHandler.removeCallbacks(timerRunnable)
        timerHandler.post(timerRunnable)
    }

    override fun onStop() {
        super.onStop()
        timerHandler.removeCallbacks(timerRunnable)
    }

    override fun onDestroy() {
        super.onDestroy()
        ordersListener?.remove()
        timerHandler.removeCallbacks(timerRunnable)
    }

    private fun buildBaseScreen() {
        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#111317"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }
        setContentView(rootContainer)
    }

    private fun refreshScreen() {
        rootContainer.removeAllViews()
        ordersListener?.remove()

        val user = auth.currentUser
        if (user == null) {
            showLoginView()
        } else {
            showMainWorkspace(user.email ?: "user")
            subscribeToOrders()
        }
    }

    // ---------------- АВТОРИЗАЦИЯ ----------------

    private fun showLoginView() {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
            background = cardDrawable("#1B1F27", "#2B313E")
        }

        val title = TextView(this).apply {
            text = "gruz-app"
            textSize = 24f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }

        val subtitle = TextView(this).apply {
            text = "Вход в аккаунт"
            textSize = 14f
            setTextColor(Color.parseColor("#A0A8B8"))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(18))
        }

        val emailInput = EditText(this).apply {
            hint = "Логин (email)"
            inputType = InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            styleDarkInput()
        }

        val passInput = EditText(this).apply {
            hint = "Пароль"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            styleDarkInput()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        val loginBtn = Button(this).apply {
            text = "ВОЙТИ"
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            background = buttonDrawable("#1E9E4A")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(48)
            ).apply { topMargin = dp(18) }
            setOnClickListener {
                val email = emailInput.text.toString().trim()
                val pass = passInput.text.toString().trim()
                if (email.isEmpty() || pass.isEmpty()) {
                    toast("Введите логин и пароль")
                    return@setOnClickListener
                }
                auth.signInWithEmailAndPassword(email, pass)
                    .addOnSuccessListener { refreshScreen() }
                    .addOnFailureListener { e -> toast("Ошибка входа: ${e.message}") }
            }
        }

        card.addView(title)
        card.addView(subtitle)
        card.addView(emailInput)
        card.addView(passInput)
        card.addView(loginBtn)
        wrapper.addView(card)
        rootContainer.addView(wrapper)
    }

    // ---------------- ОСНОВНОЙ ЭКРАН ----------------

    private fun showMainWorkspace(email: String) {
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setBackgroundColor(Color.parseColor("#181C24"))
        }

        val menuBtn = Button(this).apply {
            text = "≡"
            textSize = 18f
            setTextColor(Color.WHITE)
            background = buttonDrawable("#262C38")
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(40))
            setOnClickListener { showMenuDialog(email) }
        }

        headerTitleText = TextView(this).apply {
            text = "Лента заявок"
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
            }
        }

        val createBtn = Button(this).apply {
            text = "+ Заявка"
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            background = buttonDrawable("#2563EB")
            setPadding(dp(12), 0, dp(12), 0)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40))
            setOnClickListener { showCreateOrderDialog() }
        }

        topBar.addView(menuBtn)
        topBar.addView(headerTitleText)
        topBar.addView(createBtn)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }

        ordersContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(28))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        scroll.addView(ordersContainer)
        rootContainer.addView(topBar)
        rootContainer.addView(scroll)
    }

    private fun showMenuDialog(email: String) {
        val total = allOrders.size
        val newCount = allOrders.count { it.status == "NEW" }
        val activeCount = allOrders.count { it.status == "IN_PROGRESS" }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(12))
            setBackgroundColor(Color.parseColor("#181C24"))
        }

        val info = TextView(this).apply {
            text = "$email\nВсего: $total • Новых: $newCount • В работе: $activeCount"
            setTextColor(Color.parseColor("#D6DCE8"))
            textSize = 13f
            setPadding(0, 0, 0, dp(14))
        }

        val btnAll = Button(this).apply {
            text = "Все заявки"
            setTextColor(Color.WHITE)
            background = buttonDrawable("#262C38")
        }

        val btnMyActive = Button(this).apply {
            text = "Мои в работе"
            setTextColor(Color.WHITE)
            background = buttonDrawable("#262C38")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }

        val btnCreate = Button(this).apply {
            text = "+ Создать заявку"
            setTextColor(Color.WHITE)
            background = buttonDrawable("#2563EB")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }

        val btnLogout = Button(this).apply {
            text = "ВЫЙТИ"
            setTextColor(Color.WHITE)
            background = buttonDrawable("#7F1D1D")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }

        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setView(box)
            .create()

        btnAll.setOnClickListener {
            filterMode = "ALL"
            headerTitleText.text = "Лента заявок"
            renderOrders()
            dialog.dismiss()
        }
        btnMyActive.setOnClickListener {
            filterMode = "MY_ACTIVE"
            headerTitleText.text = "Мои в работе"
            renderOrders()
            dialog.dismiss()
        }
        btnCreate.setOnClickListener {
            dialog.dismiss()
            showCreateOrderDialog()
        }
        btnLogout.setOnClickListener {
            dialog.dismiss()
            auth.signOut()
            refreshScreen()
        }

        box.addView(info)
        box.addView(btnAll)
        box.addView(btnMyActive)
        box.addView(btnCreate)
        box.addView(btnLogout)
        dialog.show()
    }

    // ---------------- СОЗДАНИЕ ЗАЯВКИ ----------------

    private fun showCreateOrderDialog() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#181C24"))
        }

        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }

        val titleInput = EditText(this).apply {
            hint = "Описание (маршрут, этажи, вес, мешки...)"
            styleDarkInput()
        }

        val typeLabel = TextView(this).apply {
            text = "Тип расчёта:"
            setTextColor(Color.parseColor("#B8C0D0"))
            setPadding(0, dp(10), 0, dp(4))
        }

        val types = listOf("Почасовка", "Ставка")
        val typeSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, types)
            setBackgroundColor(Color.parseColor("#262C38"))
        }

        val workersInput = EditText(this).apply {
            hint = "Нужно человек N (например, 2, 3, 5...)"
            setText("3")
            inputType = InputType.TYPE_CLASS_NUMBER
            styleDarkInput()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        val hourlyFieldsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        val clientRateInput = EditText(this).apply {
            hint = "Цена для клиента за час (например, 300)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            styleDarkInput()
        }

        val workerRateInput = EditText(this).apply {
            hint = "Ставка грузчику за час (любая сумма)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            styleDarkInput()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        hourlyFieldsBox.addView(clientRateInput)
        hourlyFieldsBox.addView(workerRateInput)

        val fixedCashInput = EditText(this).apply {
            hint = "Касса (итоговая сумма за заказ)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            styleDarkInput()
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        val cardInput = EditText(this).apply {
            hint = "Карта для этого заказа (реквизиты)"
            inputType = InputType.TYPE_CLASS_TEXT
            styleDarkInput()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        typeSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: android.widget.AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) {
                val isHourly = position == 0
                hourlyFieldsBox.visibility = if (isHourly) View.VISIBLE else View.GONE
                fixedCashInput.visibility = if (isHourly) View.GONE else View.VISIBLE
            }

            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }

        form.addView(titleInput)
        form.addView(typeLabel)
        form.addView(typeSpinner)
        form.addView(workersInput)
        form.addView(hourlyFieldsBox)
        form.addView(fixedCashInput)
        form.addView(cardInput)
        scroll.addView(form)

        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Новая заявка")
            .setView(scroll)
            .setPositiveButton("Создать") { _, _ ->
                val title = titleInput.text.toString().trim()
                if (title.isEmpty()) {
                    toast("Напиши описание заявки")
                    return@setPositiveButton
                }

                val isHourly = typeSpinner.selectedItemPosition == 0
                val workers = workersInput.text.toString().trim().toIntOrNull()?.coerceAtLeast(1) ?: 1
                val card = cardInput.text.toString().trim()

                val data = hashMapOf<String, Any>(
                    "title" to title,
                    "orderType" to if (isHourly) "HOURLY" else "FIXED",
                    "status" to "NEW",
                    "workersCount" to workers,
                    "cardNumber" to card,
                    "acceptedUsers" to emptyList<String>(),
                    "acceptLogs" to emptyList<String>(),
                    "createdAt" to System.currentTimeMillis()
                )

                if (isHourly) {
                    val clientRate = clientRateInput.text.toString().trim().toDoubleOrNull() ?: 0.0
                    val workerRate = workerRateInput.text.toString().trim().toDoubleOrNull() ?: 0.0
                    data["clientRatePerHour"] = clientRate
                    data["workerRatePerHour"] = workerRate
                    data["fixedCash"] = 0.0
                } else {
                    val cash = fixedCashInput.text.toString().trim().toDoubleOrNull() ?: 0.0
                    data["fixedCash"] = cash
                    data["clientRatePerHour"] = 0.0
                    data["workerRatePerHour"] = 0.0
                }

                db.collection("orders")
                    .add(data)
                    .addOnSuccessListener { toast("Заявка добавлена") }
                    .addOnFailureListener { e -> toast("Ошибка сохранения: ${e.message}") }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    // ---------------- FIRESTORE И РАСЧЁТЫ ----------------

    @Suppress("UNCHECKED_CAST")
    private fun subscribeToOrders() {
        ordersListener = db.collection("orders")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    toast("Ошибка загрузки заявок: ${error.message}")
                    return@addSnapshotListener
                }
                val docs = snapshot?.documents.orEmpty()
                allOrders = docs.map { doc ->
                    val rawAccepted = doc.get("acceptedUsers") as? List<*>
                    val acceptedList = rawAccepted?.mapNotNull { it?.toString() } ?: emptyList()

                    val rawLogs = doc.get("acceptLogs") as? List<*>
                    val logsList = rawLogs?.mapNotNull { it?.toString() } ?: emptyList()

                    OrderItem(
                        id = doc.id,
                        title = doc.getString("title").orEmpty(),
                        orderType = doc.getString("orderType") ?: "HOURLY",
                        status = doc.getString("status") ?: "NEW",
                        workersCount = (doc.getLong("workersCount") ?: 2L).toInt().coerceAtLeast(1),
                        clientRatePerHour = doc.getDouble("clientRatePerHour") ?: 0.0,
                        workerRatePerHour = doc.getDouble("workerRatePerHour") ?: 0.0,
                        fixedCash = doc.getDouble("fixedCash") ?: 0.0,
                        cardNumber = doc.getString("cardNumber").orEmpty(),
                        acceptedUsers = acceptedList,
                        acceptLogs = logsList,
                        createdAt = doc.getLong("createdAt") ?: 0L,
                        startedAt = doc.getLong("startedAt"),
                        finishedAt = doc.getLong("finishedAt"),
                        lockedHours = doc.getDouble("lockedHours")
                    )
                }
                renderOrders()
            }
    }

    private fun joinOrder(order: OrderItem) {
        val currentEmail = auth.currentUser?.email.orEmpty()
        if (currentEmail.isBlank()) {
            toast("Нет активного аккаунта")
            return
        }

        val docRef = db.collection("orders").document(order.id)
        db.runTransaction { tx ->
            val snap = tx.get(docRef)
            val currentStatus = snap.getString("status") ?: "NEW"
            val limit = (snap.getLong("workersCount") ?: order.workersCount.toLong()).toInt().coerceAtLeast(1)

            @Suppress("UNCHECKED_CAST")
            val existingUsers = (snap.get("acceptedUsers") as? List<*>)
                ?.mapNotNull { it?.toString() }
                ?.toMutableList() ?: mutableListOf()

            @Suppress("UNCHECKED_CAST")
            val existingLogs = (snap.get("acceptLogs") as? List<*>)
                ?.mapNotNull { it?.toString() }
                ?.toMutableList() ?: mutableListOf()

            if (currentStatus == "DONE") {
                throw IllegalStateException("Заказ уже выполнен")
            }
            if (existingUsers.contains(currentEmail)) {
                throw IllegalStateException("Ты уже в списке по этому заказу")
            }
            if (existingUsers.size >= limit) {
                throw IllegalStateException("Набор закрыт ($limit/$limit)")
            }

            existingUsers.add(currentEmail)
            val stamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
            existingLogs.add("$currentEmail [$stamp]")

            val newStatus = if (existingUsers.size >= limit) "IN_PROGRESS" else currentStatus
            tx.update(
                docRef,
                mapOf(
                    "acceptedUsers" to existingUsers,
                    "acceptLogs" to existingLogs,
                    "status" to newStatus
                )
            )
            null
        }.addOnSuccessListener {
            toast("Ты принят в заказ")
        }.addOnFailureListener { e ->
            toast(e.message ?: "Не удалось принять заказ")
        }
    }

    /**
     * Минимум 2.0 часа; выше — округление вверх с шагом 0.5 часа (30 минут).
     */
    private fun calcBillableHours(elapsedMillis: Long): Double {
        if (elapsedMillis <= 0L) return 2.0
        val minutes = ceil(elapsedMillis / 60_000.0)
        val halfHours = ceil(minutes / 30.0)
        return maxOf(2.0, halfHours * 0.5)
    }

    private fun formatDuration(millis: Long): String {
        val totalSec = (millis / 1000L).coerceAtLeast(0L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return String.format(Locale.getDefault(), "%02d:%02d:%02d", hours, mins, secs)
    }

    private fun formatMoney(value: Double): String {
        val rounded = value.roundToLong()
        return if (kotlin.math.abs(value - rounded) < 0.001) {
            rounded.toString()
        } else {
            String.format(Locale.getDefault(), "%.1f", value)
        }
    }

    private fun formatHours(hours: Double): String {
        val intVal = hours.toInt()
        return if (kotlin.math.abs(hours - intVal) < 0.001) {
            intVal.toString()
        } else {
            String.format(Locale.getDefault(), "%.1f", hours)
        }
    }

    private fun formatTimestamp(millis: Long): String {
        val sdf = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
        return sdf.format(Date(millis))
    }

    // ---------------- ОТРИСОВКА КАРТОЧЕК ----------------

    private fun renderOrders() {
        if (!::ordersContainer.isInitialized) return
        ordersContainer.removeAllViews()

        val currentEmail = auth.currentUser?.email.orEmpty()
        val list = when (filterMode) {
            "MY_ACTIVE" -> allOrders.filter { it.status == "IN_PROGRESS" && it.acceptedUsers.contains(currentEmail) }
            else -> allOrders
        }

        if (list.isEmpty()) {
            val emptyView = TextView(this).apply {
                text = "Заявок пока нет"
                textSize = 15f
                setTextColor(Color.parseColor("#9BA3B4"))
                setPadding(dp(16), dp(16), dp(16), dp(16))
                background = cardDrawable("#181C24", "#272D3A")
            }
            ordersContainer.addView(emptyView)
            return
        }

        val now = System.currentTimeMillis()
        for (order in list) {
            ordersContainer.addView(buildOrderCard(order, now))
        }
    }

    private fun buildOrderCard(order: OrderItem, nowMillis: Long): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(14))
            background = cardDrawable("#181C24", "#2B3240")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }

        val statusLabel = when (order.status) {
            "IN_PROGRESS" -> "• В работе"
            "DONE" -> "• Выполнена"
            else -> "• Новая"
        }
        val statusColor = when (order.status) {
            "IN_PROGRESS" -> Color.parseColor("#F59E0B")
            "DONE" -> Color.parseColor("#10B981")
            else -> Color.parseColor("#60A5FA")
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val statusText = TextView(this).apply {
            text = "$statusLabel  (${if (order.orderType == "HOURLY") "Почасовка" else "Ставка"}, мест: ${order.acceptedUsers.size}/${order.workersCount})"
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(statusColor)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val dateText = TextView(this).apply {
            text = if (order.createdAt > 0L) formatTimestamp(order.createdAt) else ""
            textSize = 12f
            setTextColor(Color.parseColor("#8D96A8"))
        }

        topRow.addView(statusText)
        topRow.addView(dateText)

        val titleView = TextView(this).apply {
            text = order.title
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, dp(6), 0, dp(4))
        }

        val logSource = if (order.acceptLogs.isNotEmpty()) order.acceptLogs else order.acceptedUsers
        val acceptedView = TextView(this).apply {
            visibility = if (logSource.isEmpty()) View.GONE else View.VISIBLE
            text = "Приняли (${order.acceptedUsers.size}/${order.workersCount}): ${logSource.joinToString(", ")}"
            textSize = 12f
            setTextColor(Color.parseColor("#F59E0B"))
            setPadding(0, 0, 0, dp(6))
        }

        // Блок таймера и расчёта
        val calcBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = cardDrawable("#12151C", "#232936")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4); bottomMargin = dp(8) }
        }

        val calcText = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#E5E9F0"))
            lineSpacingExtra = dp(3).toFloat()
        }

        val cardInfoView = TextView(this).apply {
            val cardStr = if (order.cardNumber.isBlank()) "не указана" else order.cardNumber
            text = "Карта: $cardStr"
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#93C5FD"))
            setPadding(0, dp(6), 0, 0)
        }

        if (order.orderType == "FIXED") {
            calcText.text = "Касса к получению: ${formatMoney(order.fixedCash)}"
        } else {
            val startTs = order.startedAt
            val elapsedMillis = when {
                startTs == null -> 0L
                order.status == "DONE" && order.finishedAt != null -> (order.finishedAt - startTs).coerceAtLeast(0L)
                order.status == "IN_PROGRESS" -> (nowMillis - startTs).coerceAtLeast(0L)
                else -> 0L
            }

            val billableHours = order.lockedHours ?: if (startTs != null) calcBillableHours(elapsedMillis) else 2.0
            val clientTotal = billableHours * order.clientRatePerHour * order.workersCount
            val workerTotal = billableHours * order.workerRatePerHour * order.workersCount
            val perWorker = if (order.workersCount > 0) workerTotal / order.workersCount else workerTotal

            val timerLine = when {
                startTs == null -> "Таймер: ждёт СТАРТ (мин. 2 ч)"
                order.status == "IN_PROGRESS" -> "Таймер: ${formatDuration(elapsedMillis)}  |  К расчёту: ${formatHours(billableHours)} ч"
                else -> "Отработано: ${formatDuration(elapsedMillis)}  |  К расчёту: ${formatHours(billableHours)} ч"
            }

            calcText.text = buildString {
                appendLine(timerLine)
                appendLine("С клиента (${formatMoney(order.clientRatePerHour)}/ч × ${order.workersCount}): ${formatMoney(clientTotal)}")
                append("Забрать грузчикам (${formatMoney(order.workerRatePerHour)}/ч): ${formatMoney(workerTotal)} (по ${formatMoney(perWorker)} на чел.)")
            }
        }

        // Расчёт сверху, карта ниже расчёта
        calcBox.addView(calcText)
        calcBox.addView(cardInfoView)

        card.addView(topRow)
        card.addView(titleView)
        card.addView(acceptedView)
        card.addView(calcBox)
        card.addView(buildActionButtons(order, nowMillis))

        return card
    }

    private fun buildActionButtons(order: OrderItem, nowMillis: Long): View {
        val currentEmail = auth.currentUser?.email.orEmpty()
        val isJoined = order.acceptedUsers.contains(currentEmail)
        val hasFreeSlots = order.acceptedUsers.size < order.workersCount

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        if (order.status != "DONE") {
            if (!isJoined && hasFreeSlots) {
                val acceptBtn = Button(this).apply {
                    text = "ПРИНЯТЬ (${order.acceptedUsers.size}/${order.workersCount})"
                    setTextColor(Color.WHITE)
                    setTypeface(typeface, Typeface.BOLD)
                    background = buttonDrawable("#2563EB")
                    layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                        marginEnd = dp(6)
                    }
                    setOnClickListener { joinOrder(order) }
                }
                row1.addView(acceptBtn)
            } else if (!hasFreeSlots && !isJoined) {
                val closedView = TextView(this).apply {
                    text = "Набор закрыт (${order.acceptedUsers.size}/${order.workersCount})"
                    textSize = 12f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(Color.parseColor("#9BA3B4"))
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                        marginEnd = dp(6)
                    }
                }
                row1.addView(closedView)
            }

            if (order.startedAt == null) {
                val startBtn = Button(this).apply {
                    text = "СТАРТ"
                    setTextColor(Color.WHITE)
                    setTypeface(typeface, Typeface.BOLD)
                    background = buttonDrawable("#D97706")
                    layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                        marginEnd = dp(6)
                    }
                    setOnClickListener {
                        val updates = mutableMapOf<String, Any>(
                            "status" to "IN_PROGRESS",
                            "startedAt" to System.currentTimeMillis()
                        )
                        val updatedUsers = order.acceptedUsers.toMutableList()
                        val updatedLogs = order.acceptLogs.toMutableList()
                        if (currentEmail.isNotBlank() && !updatedUsers.contains(currentEmail) && updatedUsers.size < order.workersCount) {
                            updatedUsers.add(currentEmail)
                            val stamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
                            updatedLogs.add("$currentEmail [$stamp]")
                            updates["acceptedUsers"] = updatedUsers
                            updates["acceptLogs"] = updatedLogs
                        }
                        db.collection("orders").document(order.id)
                            .update(updates)
                            .addOnFailureListener { e -> toast("Ошибка старта: ${e.message}") }
                    }
                }
                row1.addView(startBtn)
            }

            val finishBtn = Button(this).apply {
                text = "ЗАВЕРШИТЬ"
                setTextColor(Color.WHITE)
                setTypeface(typeface, Typeface.BOLD)
                background = buttonDrawable("#1D4ED8")
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
                setOnClickListener {
                    val finishTs = System.currentTimeMillis()
                    val effectiveStart = order.startedAt ?: finishTs
                    val elapsed = (finishTs - effectiveStart).coerceAtLeast(0L)
                    val finalHours = if (order.orderType == "HOURLY") calcBillableHours(elapsed) else 0.0

                    val updates = mutableMapOf<String, Any>(
                        "status" to "DONE",
                        "finishedAt" to finishTs
                    )
                    if (order.startedAt == null) {
                        updates["startedAt"] = effectiveStart
                    }
                    if (order.orderType == "HOURLY") {
                        updates["lockedHours"] = finalHours
                    }

                    db.collection("orders").document(order.id)
                        .update(updates)
                        .addOnSuccessListener { toast("Заявка выполнена") }
                        .addOnFailureListener { e -> toast("Ошибка завершения: ${e.message}") }
                }
            }
            row1.addView(finishBtn)
        }

        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }

        val calcBtn = Button(this).apply {
            text = "РАСЧЁТ / ЛОГИ"
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            background = buttonDrawable("#0F766E")
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener { showCalculationDetails(order, nowMillis) }
        }

        val deleteBtn = Button(this).apply {
            text = "УДАЛИТЬ"
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            background = buttonDrawable("#5C1D24")
            layoutParams = LinearLayout.LayoutParams(dp(96), dp(40))
            setOnClickListener {
                db.collection("orders").document(order.id)
                    .delete()
                    .addOnSuccessListener { toast("Заявка удалена") }
                    .addOnFailureListener { e -> toast("Ошибка удаления: ${e.message}") }
            }
        }

        row2.addView(calcBtn)
        row2.addView(deleteBtn)

        if (row1.childCount > 0) container.addView(row1)
        container.addView(row2)
        return container
    }

    private fun showCalculationDetails(order: OrderItem, nowMillis: Long) {
        val logsText = if (order.acceptLogs.isNotEmpty()) {
            order.acceptLogs.joinToString("\n") { "• $it" }
        } else if (order.acceptedUsers.isNotEmpty()) {
            order.acceptedUsers.joinToString("\n") { "• $it" }
        } else {
            "• Никто ещё не принял"
        }

        val cardStr = if (order.cardNumber.isBlank()) "не указана" else order.cardNumber

        val message = if (order.orderType == "FIXED") {
            """
            Режим: Ставка
            Мест: ${order.acceptedUsers.size}/${order.workersCount}
            Касса: ${formatMoney(order.fixedCash)}

            Логи принявших:
            $logsText

            Карта: $cardStr
            """.trimIndent()
        } else {
            val startTs = order.startedAt
            val elapsed = when {
                startTs == null -> 0L
                order.status == "DONE" && order.finishedAt != null -> (order.finishedAt - startTs).coerceAtLeast(0L)
                order.status == "IN_PROGRESS" -> (nowMillis - startTs).coerceAtLeast(0L)
                else -> 0L
            }
            val hours = order.lockedHours ?: if (startTs != null) calcBillableHours(elapsed) else 2.0
            val clientSum = hours * order.clientRatePerHour * order.workersCount
            val workerSum = hours * order.workerRatePerHour * order.workersCount
            val perPerson = workerSum / order.workersCount

            """
            Режим: Почасовка
            Факт время: ${if (startTs != null) formatDuration(elapsed) else "00:00:00"}
            К расчёту: ${formatHours(hours)} ч (мин. 2 ч, шаг 0.5 ч)
            Мест: ${order.acceptedUsers.size}/${order.workersCount}

            С клиента (${formatMoney(order.clientRatePerHour)}/ч): ${formatMoney(clientSum)}
            Забрать грузчикам (${formatMoney(order.workerRatePerHour)}/ч): ${formatMoney(workerSum)}
            На каждого грузчика: ${formatMoney(perPerson)}

            Логи принявших:
            $logsText

            Карта: $cardStr
            """.trimIndent()
        }

        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Расчёт и логи заявки")
            .setMessage(message)
            .setPositiveButton("ОК", null)
            .show()
    }

    // ---------------- УТИЛИТЫ ----------------

    private fun EditText.styleDarkInput() {
        setTextColor(Color.WHITE)
        setHintTextColor(Color.parseColor("#8892A6"))
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = cardDrawable("#222733", "#363E52")
    }

    private fun buttonDrawable(hexColor: String): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(8).toFloat()
            setColor(Color.parseColor(hexColor))
        }
    }

    private fun cardDrawable(fillHex: String, strokeHex: String): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(10).toFloat()
            setColor(Color.parseColor(fillHex))
            setStroke(dp(1), Color.parseColor(strokeHex))
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
