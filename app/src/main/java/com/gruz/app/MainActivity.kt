package com.gruz.app

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query

class MainActivity : AppCompatActivity() {

    private companion object {
        const val SUPER_ADMIN_EMAIL = "bytovskij02@gmail.com"
        val ADMIN_EMAILS = setOf(
            "bytovskij02@gmail.com"
        )
    }

    private lateinit var auth: FirebaseAuth
    private lateinit var db: FirebaseFirestore
    private var ordersListener: ListenerRegistration? = null

    private lateinit var loginContainer: LinearLayout
    private lateinit var homeContainer: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var roleText: TextView
    private lateinit var formCard: LinearLayout
    private lateinit var viewerNoticeCard: LinearLayout
    private lateinit var orderInput: EditText
    private lateinit var ordersListContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        auth = FirebaseAuth.getInstance()
        db = FirebaseFirestore.getInstance()

        val scrollRoot = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(Color.parseColor("#121417"))
        }

        val rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 64, 40, 64)
        }

        // --- Экран входа ---
        loginContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeCardDrawable("#1C2026", "#2E3540")
            setPadding(36, 40, 36, 40)
        }

        val bannerImage = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                260
            ).apply {
                bottomMargin = 28
            }
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = makeBannerDrawable("#263248", "#161B22")
        }

        val titleView = TextView(this).apply {
            text = "GRUZ-APP • ВХОД"
            textSize = 24f
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, 24)
        }

        val emailInput = styleInput(
            EditText(this).apply {
                hint = "Почта (email)"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            }
        )

        val passwordInput = styleInput(
            EditText(this).apply {
                hint = "Пароль"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
        )

        val loginButton = styleButton(
            Button(this).apply {
                text = "ВОЙТИ"
                setOnClickListener {
                    val email = emailInput.text.toString().trim()
                    val password = passwordInput.text.toString().trim()

                    if (email.isEmpty() || password.isEmpty()) {
                        Toast.makeText(
                            this@MainActivity,
                            "Введи почту и пароль",
                            Toast.LENGTH_SHORT
                        ).show()
                        return@setOnClickListener
                    }

                    isEnabled = false
                    auth.signInWithEmailAndPassword(email, password)
                        .addOnSuccessListener {
                            isEnabled = true
                            showHomeScreen()
                        }
                        .addOnFailureListener { e ->
                            isEnabled = true
                            Toast.makeText(
                                this@MainActivity,
                                "Ошибка входа: ${e.localizedMessage}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                }
            },
            "#2563EB"
        )

        loginContainer.addView(bannerImage)
        loginContainer.addView(titleView)
        loginContainer.addView(emailInput)
        loginContainer.addView(passwordInput)
        loginContainer.addView(loginButton)

        // --- Рабочий экран заявок ---
        homeContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        val headerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeCardDrawable("#1C2026", "#2E3540")
            setPadding(32, 28, 32, 28)
        }

        val headerPhoto = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                210
            ).apply {
                bottomMargin = 20
            }
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = makeBannerDrawable("#1E3A5F", "#14181F")
        }

        statusText = TextView(this).apply {
            textSize = 17f
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, 8)
        }

        roleText = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#60A5FA"))
        }

        headerCard.addView(headerPhoto)
        headerCard.addView(statusText)
        headerCard.addView(roleText)

        formCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeCardDrawable("#1C2026", "#2E3540")
            setPadding(32, 28, 32, 28)
            visibility = View.GONE
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = 24
            layoutParams = lp
        }

        val addOrderTitle = TextView(this).apply {
            text = "Новая заявка (только админы)"
            textSize = 20f
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, 16)
        }

        orderInput = styleInput(
            EditText(this).apply {
                hint = "Откуда -> куда, вес/объём, этаж, детали..."
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                minLines = 2
            }
        )

        val addOrderButton = styleButton(
            Button(this).apply {
                text = "ДОБАВИТЬ ЗАЯВКУ"
                setOnClickListener { addOrder() }
            },
            "#16A34A"
        )

        formCard.addView(addOrderTitle)
        formCard.addView(orderInput)
        formCard.addView(addOrderButton)

        viewerNoticeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeCardDrawable("#1C2026", "#374151")
            setPadding(28, 22, 28, 22)
            visibility = View.GONE
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = 24
            layoutParams = lp
        }

        val viewerNoticeText = TextView(this).apply {
            text = "Режим просмотра: добавлять заявки могут только администраторы."
            textSize = 15f
            setTextColor(Color.parseColor("#9CA3AF"))
        }
        viewerNoticeCard.addView(viewerNoticeText)

        val feedTitle = TextView(this).apply {
            text = "Лента заявок"
            textSize = 20f
            setTextColor(Color.WHITE)
            setPadding(4, 32, 4, 16)
        }

        ordersListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val logoutButton = styleButton(
            Button(this).apply {
                text = "ВЫЙТИ"
                setOnClickListener {
                    ordersListener?.remove()
                    ordersListener = null
                    auth.signOut()
                    ordersListContainer.removeAllViews()
                    showLoginScreen()
                }
            },
            "#374151"
        ).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = 32
            layoutParams = lp
        }

        homeContainer.addView(headerCard)
        homeContainer.addView(formCard)
        homeContainer.addView(viewerNoticeCard)
        homeContainer.addView(feedTitle)
        homeContainer.addView(ordersListContainer)
        homeContainer.addView(logoutButton)

        rootLayout.addView(loginContainer)
        rootLayout.addView(homeContainer)
        scrollRoot.addView(rootLayout)

        setContentView(scrollRoot)

        if (auth.currentUser != null) {
            showHomeScreen()
        } else {
            showLoginScreen()
        }
    }

    override fun onDestroy() {
        ordersListener?.remove()
        ordersListener = null
        super.onDestroy()
    }

    private fun isSuperAdmin(email: String?): Boolean {
        return email.equals(SUPER_ADMIN_EMAIL, ignoreCase = true)
    }

    private fun canCreateOrder(email: String?): Boolean {
        if (email == null) return false
        return ADMIN_EMAILS.any { it.equals(email, ignoreCase = true) }
    }

    private fun addOrder() {
        val text = orderInput.text.toString().trim()
        val user = auth.currentUser
        val authorEmail = user?.email

        if (user == null || authorEmail == null) {
            Toast.makeText(this, "Сначала войди в аккаунт", Toast.LENGTH_SHORT).show()
            return
        }

        if (!canCreateOrder(authorEmail)) {
            Toast.makeText(
                this,
                "Нет прав: добавлять заявки могут только админы",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        if (text.isEmpty()) {
            Toast.makeText(this, "Напиши описание заявки", Toast.LENGTH_SHORT).show()
            return
        }

        val orderData = hashMapOf(
            "text" to text,
            "authorEmail" to authorEmail,
            "isSuperAdminAuthor" to isSuperAdmin(authorEmail),
            "status" to "Новая",
            "createdAt" to System.currentTimeMillis()
        )

        db.collection("orders")
            .add(orderData)
            .addOnSuccessListener {
                orderInput.text.clear()
                Toast.makeText(this, "Заявка добавлена", Toast.LENGTH_SHORT).show()
            }
            .addOnFailureListener { e ->
                Toast.makeText(
                    this,
                    "Ошибка сохранения: ${e.localizedMessage}",
                    Toast.LENGTH_LONG
                ).show()
            }
    }

    private fun subscribeToOrders() {
        ordersListener?.remove()
        ordersListener = db.collection("orders")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .addSnapshotListener { snapshots, error ->
                if (auth.currentUser == null) return@addSnapshotListener

                if (error != null) {
                    Toast.makeText(
                        this,
                        "Ошибка ленты: ${error.localizedMessage}",
                        Toast.LENGTH_LONG
                    ).show()
                    return@addSnapshotListener
                }

                ordersListContainer.removeAllViews()

                if (snapshots == null || snapshots.isEmpty) {
                    val emptyCard = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = makeCardDrawable("#1C2026", "#2E3540")
                        setPadding(28, 24, 28, 24)
                    }
                    val emptyView = TextView(this).apply {
                        text = "Заявок пока нет"
                        textSize = 16f
                        setTextColor(Color.parseColor("#9CA3AF"))
                    }
                    emptyCard.addView(emptyView)
                    ordersListContainer.addView(emptyCard)
                    return@addSnapshotListener
                }

                for (doc in snapshots.documents) {
                    val orderText = doc.getString("text") ?: ""
                    val author = doc.getString("authorEmail") ?: "неизвестно"
                    val status = doc.getString("status") ?: "Новая"
                    val authorBadge = if (isSuperAdmin(author)) " [СУПЕРАДМИН]" else ""

                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = makeCardDrawable("#1C2026", "#2E3540")
                        setPadding(28, 24, 28, 24)
                        val lp = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        )
                        lp.bottomMargin = 18
                        layoutParams = lp
                    }

                    val statusLine = TextView(this).apply {
                        text = "● $status"
                        textSize = 14f
                        setTextColor(Color.parseColor("#34D399"))
                        setPadding(0, 0, 0, 8)
                    }

                    val bodyLine = TextView(this).apply {
                        text = orderText
                        textSize = 17f
                        setTextColor(Color.WHITE)
                        setPadding(0, 0, 0, 12)
                    }

                    val authorLine = TextView(this).apply {
                        text = "Создал: $author$authorBadge"
                        textSize = 13f
                        setTextColor(Color.parseColor("#9CA3AF"))
                    }

                    card.addView(statusLine)
                    card.addView(bodyLine)
                    card.addView(authorLine)
                    ordersListContainer.addView(card)
                }
            }
    }

    private fun styleInput(editText: EditText): EditText {
        return editText.apply {
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#6B7280"))
            background = makeCardDrawable("#121417", "#374151")
            setPadding(24, 22, 24, 22)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.bottomMargin = 20
            layoutParams = lp
        }
    }

    private fun styleButton(button: Button, hexColor: String): Button {
        return button.apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 20f
                setColor(Color.parseColor(hexColor))
            }
            setPadding(24, 24, 24, 24)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            layoutParams = lp
        }
    }

    private fun makeCardDrawable(fillHex: String, strokeHex: String): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 24f
            setColor(Color.parseColor(fillHex))
            setStroke(2, Color.parseColor(strokeHex))
        }
    }

    private fun makeBannerDrawable(startHex: String, endHex: String): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.parseColor(startHex), Color.parseColor(endHex))
        ).apply {
            cornerRadius = 20f
        }
    }

    private fun showLoginScreen() {
        homeContainer.visibility = View.GONE
        loginContainer.visibility = View.VISIBLE
    }

    private fun showHomeScreen() {
        val userEmail = auth.currentUser?.email ?: "пользователь"
        val superAdmin = isSuperAdmin(userEmail)
        val adminAccess = canCreateOrder(userEmail)

        statusText.text = "Аккаунт: $userEmail"
        roleText.text = when {
            superAdmin -> "Роль: СУПЕРАДМИНИСТРАТОР (создание заявок доступно)"
            adminAccess -> "Роль: АДМИНИСТРАТОР (создание заявок доступно)"
            else -> "Роль: пользователь (только просмотр ленты)"
        }

        if (adminAccess) {
            formCard.visibility = View.VISIBLE
            viewerNoticeCard.visibility = View.GONE
        } else {
            formCard.visibility = View.GONE
            viewerNoticeCard.visibility = View.VISIBLE
        }

        loginContainer.visibility = View.GONE
        homeContainer.visibility = View.VISIBLE
        subscribeToOrders()
    }
}
