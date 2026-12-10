package com.gruz.app

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore

class MainActivity : AppCompatActivity() {

    private lateinit var auth: FirebaseAuth
    private lateinit var db: FirebaseFirestore

    private lateinit var loginContainer: LinearLayout
    private lateinit var homeContainer: LinearLayout
    private lateinit var statusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        auth = FirebaseAuth.getInstance()
        db = FirebaseFirestore.getInstance()

        val rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
        }

        loginContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val titleView = TextView(this).apply {
            text = "Вход в gruz-app"
            textSize = 24f
            setPadding(0, 0, 0, 32)
        }

        val emailInput = EditText(this).apply {
            hint = "Почта (email)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setPadding(24, 24, 24, 24)
        }

        val passwordInput = EditText(this).apply {
            hint = "Пароль"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(24, 24, 24, 24)
        }

        val loginButton = Button(this).apply {
            text = "Войти"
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
        }

        loginContainer.addView(titleView)
        loginContainer.addView(emailInput)
        loginContainer.addView(passwordInput)
        loginContainer.addView(loginButton)

        homeContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        statusText = TextView(this).apply {
            textSize = 20f
            setPadding(0, 0, 0, 32)
        }

        val logoutButton = Button(this).apply {
            text = "Выйти"
            setOnClickListener {
                auth.signOut()
                showLoginScreen()
            }
        }

        homeContainer.addView(statusText)
        homeContainer.addView(logoutButton)

        rootLayout.addView(loginContainer)
        rootLayout.addView(homeContainer)

        setContentView(rootLayout)

        if (auth.currentUser != null) {
            showHomeScreen()
        } else {
            showLoginScreen()
        }
    }

    private fun showLoginScreen() {
        homeContainer.visibility = View.GONE
        loginContainer.visibility = View.VISIBLE
    }

    private fun showHomeScreen() {
        val userEmail = auth.currentUser?.email ?: "пользователь"
        statusText.text = "Вход выполнен: $userEmail"
        loginContainer.visibility = View.GONE
        homeContainer.visibility = View.VISIBLE
    }
}
