package com.oxtak.grokaudit

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowInsets
import android.window.OnBackInvokedDispatcher

/** Keeps account navigation in an Oxtak-owned window. */
internal class AccountActivity : Activity() {
    private lateinit var account: AccountScreen

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        account = AccountScreen(
            this, savedInstanceState?.getBoolean(CREATING) == true, ::signIn, ::continueToOxtak,
        )
        setContentView(account)
        window.decorView.windowInsetsController?.hide(WindowInsets.Type.systemBars())
        onBackInvokedDispatcher.registerOnBackInvokedCallback(
            OnBackInvokedDispatcher.PRIORITY_DEFAULT, account::goBack,
        )
        showLoginResult(savedInstanceState ?: intent.extras)
    }

    override fun onNewIntent(next: Intent) {
        super.onNewIntent(next)
        setIntent(next)
        account.showPremium()
        account.showSignInOpening(false)
        showLoginResult(next.extras)
        reportAccountAfterDraw()
    }

    private fun showLoginResult(result: Bundle?) {
        if (result == null) return
        val error = result.getString(SIGN_IN_ERROR)
        val notice = result.getString(LOGIN_NOTICE)
        when {
            result.getBoolean(LOGIN_SUCCEEDED) -> account.showLoginSuccess()
            error != null -> account.showSignInError(error)
            notice != null || result.getBoolean(LOGIN_PAGE) -> account.showLogin(notice)
        }
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        account.goBack()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(CREATING, account.creating)
        outState.putBoolean(LOGIN_PAGE, account.showingLogin)
        outState.putBoolean(LOGIN_SUCCEEDED, account.successful)
        outState.putString(SIGN_IN_ERROR, account.failureMessage)
        outState.putString(LOGIN_NOTICE, account.loginNotice.takeUnless { account.creating })
        super.onSaveInstanceState(outState)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) reportAccountAfterDraw()
    }

    private fun reportAccountAfterDraw() {
        account.postOnAnimation {
            account.postOnAnimation {
                if (hasWindowFocus() && !isFinishing && !isDestroyed &&
                    ProbeService.connected?.accountVisible() == true) {
                    account.showSignInError(INCOMPLETE_LOGIN)
                }
            }
        }
    }

    private fun signIn() {
        val service = ProbeService.connected
        if (service == null) {
            account.showSignInError("Oxtak’s accessibility service is unavailable.")
            return
        }
        account.showSignInOpening(true)
        service.openOfficialSignIn()?.let(account::showSignInError)
    }

    private fun continueToOxtak() {
        startActivity(Intent(this, ProbeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
        finish()
    }

    companion object {
        private const val CREATING = "creating"
        private const val LOGIN_PAGE = "login_page"
        private const val SIGN_IN_ERROR = "sign_in_error"
        private const val LOGIN_NOTICE = "login_notice"
        private const val LOGIN_SUCCEEDED = "login_succeeded"
        const val INCOMPLETE_LOGIN = "The browser closed before login was confirmed."

        fun intent(
            context: Context,
            error: String? = null,
            loginSucceeded: Boolean = false,
            loginNotice: String? = null,
        ): Intent = Intent(context, AccountActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                .putExtra(SIGN_IN_ERROR, error)
                .putExtra(LOGIN_SUCCEEDED, loginSucceeded)
                .putExtra(LOGIN_NOTICE, loginNotice)
    }
}
