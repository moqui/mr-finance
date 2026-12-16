package org.moqui.mrfinance

import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import android.hardware.biometrics.BiometricManager.Authenticators.*
import android.hardware.biometrics.BiometricPrompt
import android.os.Build.VERSION.SDK_INT
import android.os.CancellationSignal
import javax.crypto.Cipher
import com.plaid.link.OpenPlaidLink
import com.plaid.link.Plaid as LinkSdk
import com.plaid.link.configuration.LinkTokenConfiguration
import com.plaid.link.result.LinkSuccess

class FinanceActivity : ComponentActivity() {
    private companion object {
        val busy = java.util.concurrent.atomic.AtomicBoolean()
    }
    private var probe: VaultCheck? = null
    private val idleLock = Runnable { home() }
    private var sensitive = false
    override fun onUserInteraction() {
        super.onUserInteraction()
        if (sensitive) armLock()
    }
    private fun armLock() {
        sensitive = true
        scroll.removeCallbacks(idleLock)
        scroll.postDelayed(idleLock, 120_000)
    }
    private var secretInput: EditText? = null
    private var book = "Personal"
    private val vault by lazy { Vault(this) }
    private var page = 0
    private val checks = java.util.concurrent.Executors.newSingleThreadExecutor()
    @Volatile private var generation = 0
    private var setup = false
    private var token: ByteArray? = null
    private var prompt: CancellationSignal? = null
    private var legacy = false
    private enum class Task { VIEW, LINK, FINISH, REMOVE, RESET, SAVE }
    private var task = Task.VIEW
    private var linking = false
    private var updating = false
    private var resultToken = ""
    private var bank = ""
    private val link = registerForActivityResult(OpenPlaidLink()) { result ->
        if (!linking) return@registerForActivityResult home("Session expired. Open your accounts again.")
        linking = false
        if (result !is LinkSuccess) return@registerForActivityResult home("Plaid closed. Open your accounts to try again.")
        if (updating) authenticate()
        else {
            resultToken = result.publicToken
            bank = result.metadata.institution?.id.orEmpty()
            authenticate(Task.FINISH)
        }
    }
    private val back = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = home()
    }
    private val unlock = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (!legacy) return@registerForActivityResult
        legacy = false
        if (it.resultCode == RESULT_OK) runCatching { access(vault.prepare(token != null)) }.onFailure { failed() }
        else home()
    }
    private val ink = Color.rgb(24,45,43)
    private val teal = Color.rgb(0,103,92)
    private val gray = Color.rgb(80,99,96)
    private lateinit var pane: LinearLayout
    private lateinit var scroll: ScrollView
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (android.os.Build.VERSION.SDK_INT >= 31) window.setHideOverlayWindows(true)
        scroll = ScrollView(this).apply { setBackgroundColor(Color.rgb(248,249,247)); isFillViewport = true }
        pane = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24),dp(26),dp(24),dp(36)) }
        scroll.addView(pane)
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, w ->
            val b = w.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(b.left,b.top,b.right,b.bottom)
            w
        }
        if (SDK_INT >= 29) scroll.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        scroll.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        setContentView(scroll)
        onBackPressedDispatcher.addCallback(this,back)

        home()
    }
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val blocked = MotionEvent.FLAG_WINDOW_IS_OBSCURED or
            (if (SDK_INT >= 29) MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED else 0)
        if (event.flags and blocked != 0) return false
        return super.dispatchTouchEvent(event)
    }
    override fun onStop() {
        super.onStop()
        secretInput?.text?.clear()
        if (!legacy && !linking && !setup && prompt == null) {
            home()
        }
    }
    override fun onDestroy() {
        token?.fill(0)
        prompt?.cancel()
        scroll.removeCallbacks(idleLock)
        probe?.let { runCatching { it.store.remove() } }
        checks.shutdownNow()
        super.onDestroy()
    }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun text(value: String, size: Int = 16, color: Int = gray, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            if (bold) setTypeface(null, Typeface.BOLD)
            setPadding(0,dp(8),0,dp(8))
            pane.addView(this)
        }
    private fun action(label: String, primary: Boolean = true, run: () -> Unit) {
        val button = Button(this).apply {
            text = label
            textSize = 16f
            isAllCaps = false
            minHeight = dp(54)
            filterTouchesWhenObscured = true
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(if (primary) teal else Color.rgb(229,241,238))
            }
            setTextColor(if (primary) Color.WHITE else teal)
            setOnClickListener { org.moqui.mobile.IssueReport.trace(if (primary) "A11" else "A12"); run() }
        }
        pane.addView(button, LinearLayout.LayoutParams(-1,-2).apply { topMargin = dp(12) })
    }
    private fun header(title: String) {
        page++
        secretInput?.text?.clear()
        secretInput = null
        pane.removeAllViews()
        scroll.scrollTo(0,0)
        val logo = text("  Mr. Finance",23,ink,true)
        val blank = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        blank.setBounds(0,0,dp(46),dp(46))
        logo.setCompoundDrawables(blank,null,null,null)
        logo.post {
            if (logo.isAttachedToWindow) {
                val icon = getDrawable(applicationInfo.icon)
                icon?.setBounds(0,0,dp(46),dp(46))
                logo.setCompoundDrawables(icon,null,null,null)
            }
        }
        logo.gravity = Gravity.CENTER_VERTICAL
        logo.typeface = Typeface.SERIF
        pane.removeView(logo)
        pane.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(logo,LinearLayout.LayoutParams(0,-2,1f))
            addView(org.moqui.mobile.IssueReport.menu(this@FinanceActivity).apply { setTextColor(ink) },dp(48),dp(48))
        })
        text(title,29,ink,true)
    }
    private fun home(error: String = "") {
        generation++
        balances=emptyMap();currency="USD";ledger=Ledger();proposed=null;undoLedger=null;filter="";reviewOnly=false;tab="Home";month=java.time.YearMonth.now()
        org.moqui.mobile.IssueReport.stopSharing()
        setup = false
        sensitive = false
        scroll.removeCallbacks(idleLock)
        probe?.let { runCatching { it.store.remove() } }
        probe = null
        prompt?.cancel()
        prompt = null
        token?.fill(0)
        token = null
        back.isEnabled = false
        resultToken = ""
        bank = ""
        val linked = vault.exists()
        header(if (linked) "Unlock your accounts" else "Connect Mercury with Plaid")
        if (error.isNotEmpty()) text(error,16,Color.rgb(155,59,35))
        text(book + "  ·  Mercury",17,teal,true)
        if (linked) {
            action("Unlock") { authenticate() }
            action("Plaid settings",false) { settings() }
        } else {
            text("Use your own Plaid Trial to see balances and 30 days of transactions on this phone.")
            action("Enter Plaid keys") { connect() }
            action("Set up my Plaid Trial",false) { guide() }
        }
        action("Test hardware vault",false) { checkVault() }
        val next = if (book == "Personal") "Company" else "Personal"
        action("Switch to " + next,false) { book = next; home() }
        val currentPage = page
        checks.execute {
            val origin = getSharedPreferences("finance-link",MODE_PRIVATE).contains("origin")
            val oldTokens = listOf("Personal","Company").mapNotNull { old ->
                val direct = Vault(this,"finance.mercury.v1." + old)
                if (direct.exists()) old to direct else null
            }
            runOnUiThread {
                if (isDestroyed || isFinishing || page != currentPage) return@runOnUiThread
                if (origin) text("Disconnect any previous computer connection separately before linking the same login.",14)
                for ((old,direct) in oldTokens) {
                    text("Revoke your old $old API token in Mercury. It cannot be used with Plaid.",14)
                    action("Delete old $old token from phone",false) {
                        try { direct.remove(); home() } catch (_: Exception) { failed() }
                    }
                }
            }
        }
    }
    private fun checkVault() {
        back.isEnabled = true
        header("Hardware vault test")
        text("Offline test with disposable data. No Plaid keys or accounts are opened.")
        val test = VaultCheck(this)
        probe = test
        try {
            text(test.hardware(),16,teal,true)
            if (!getSystemService(KeyguardManager::class.java).isDeviceSecure) {
                val blocked = runCatching { test.store.prepare(true) }.isFailure
                test.store.remove()
                check(blocked)
                text("No secure screen lock. Protected vault creation was blocked.",16,teal,true)
                text("Set a PIN or password to test authenticated unlock.")
            } else if (SDK_INT >= 30) {
                test.unauthorized()
                text(test.store.protection + " refused an operation without an unlock.",16,teal,true)
                text("Optional: authenticate twice to write and reopen disposable data.")
                action("Test authenticated unlock") { checkUnlock(test,true) }
            } else text("Per-operation checks require Android 11 or later.")
        } catch (_: Exception) {
            text("Hardware vault test incomplete. Do not enter keys on this device.",16,Color.rgb(155,59,35),true)
        }
        action("Done",false) { home() }
    }
    private fun checkUnlock(test: VaultCheck, write: Boolean) {
        if (SDK_INT < 30 || probe !== test) return
        header(if (write) "Encrypt test data" else "Reopen test data")
        val id = ++generation
        try {
            val cipher = test.store.prepare(write)
            val signal = CancellationSignal()
            prompt = signal
            BiometricPrompt.Builder(this).setTitle("Test Mr. Finance vault")
                .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL).build()
                .authenticate(BiometricPrompt.CryptoObject(cipher),signal,mainExecutor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationError(code: Int, message: CharSequence) {
                            if (generation == id) home("Test canceled. No bank connection was opened.")
                        }
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            if (generation != id) return
                            prompt = null
                            try {
                                check(result.cryptoObject?.cipher === cipher)
                                if (write) {
                                    test.write(cipher)
                                    action("Unlock again to verify") { checkUnlock(test,false) }
                                } else {
                                    test.read(cipher)
                                    test.store.remove()
                                    header("Authenticated unlock passed")
                                    text(test.store.protection + " protected the test data. Test key deleted.")
                                    action("Done") { home() }
                                }
                            } catch (_: Exception) { home("Vault test failed. Do not enter keys.") }
                        }
                    })
        } catch (_: Exception) { home("Vault test failed. Do not enter keys.") }
    }
    private fun settings() {
        back.isEnabled = true
        header("Plaid settings")
        text("Disconnect removes the $book connection from Plaid. It does not restore Trial slots.")
        action("Disconnect $book",false) { authenticate(Task.REMOVE) }
        action("Manage accounts",false) { authenticate(Task.LINK) }
        text("To change projects, disconnect both views first. Then delete your saved keys.",14)
        action("Delete unlinked keys",false) { authenticate(Task.RESET) }
        action("Back",false) { home() }
    }
    private fun open(path: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse("https://dashboard.plaid.com/" + path))) }
        catch (_: Exception) { Toast.makeText(this,"Visit dashboard.plaid.com/" + path,Toast.LENGTH_LONG).show() }
    }
    private fun guide() {
        setup = true
        back.isEnabled = true
        header("Set up your Plaid Trial")
        text("1   Create a developer account. Apply for Trial with Transactions. Wait for production access.")
        action("Create Plaid account",false) { open("signup") }
        action("Apply for Trial",false) { open("trial-plan") }
        text("2   Under Allowed Android package names, add this name and save.")
        text("org.moqui.mrfinance",17,teal,true).setTextIsSelectable(true)
        action("Open API settings",false) { open("developers/api") }
        text("3   Open the default Link customization. In Data Transparency choose your use case. Enable multiple accounts in Account Select. Publish.")
        action("Open Link settings",false) { open("link") }
        action("Enter Plaid keys") { connect() }
    }
    private fun connect() {
        setup = true
        back.isEnabled = true
        armLock()
        header("Your Plaid keys")
        text("Copy the client ID from Build → Keys. Return here and paste it. Repeat for the Production secret.")
        action("Open Plaid keys",false) { open("developers/keys") }
        fun field(label: String) = object : EditText(this@FinanceActivity) {
            override fun onTextContextMenuItem(id: Int): Boolean {
                val handled = super.onTextContextMenuItem(id)
                if (handled && SDK_INT >= 28 && (id == android.R.id.paste || id == android.R.id.pasteAsPlainText)) {
                    val clipboard = getSystemService(android.content.ClipboardManager::class.java)
                    runCatching {
                        val clip = clipboard.primaryClip
                        if (clip != null && clip.itemCount == 1 && text.length >= 8 &&
                            android.text.TextUtils.equals(clip.getItemAt(0).text,text)) clipboard.clearPrimaryClip()
                    }
                }
                return handled
            }
        }.apply {
            hint = label
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            filterTouchesWhenObscured = true
            imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            setSingleLine()
            pane.addView(this)
        }
        val client = field("Client ID")
        val secret = field("Production secret")
        secretInput = secret
        text("Use only your own project. Plaid advises against phone storage. Hardware encryption protects saved keys. A compromised phone can read them during use.",14)
        text("Clear clipboard history. Never enter your bank password here.",14)
        action("Save and open Plaid") {
            val cid = client.text.toString().trim()
            val key = secret.text.toString().trim()
            if (cid.length !in 8..256) client.error = "Paste your Plaid client ID."
            else if (key.length !in 16..256) secret.error = "Paste your Production secret."
            else {
                client.text.clear()
                secret.text.clear()
                sensitive = false
                scroll.removeCallbacks(idleLock)
                setup = false
                token = Plaid.project(cid,key).toString().toByteArray()
                authenticate(Task.LINK)
            }
        }
        action("Cancel",false) { home() }
    }
    private fun failed() {
        home("Could not unlock the hardware vault. Check your screen lock. If the key was lost, revoke access in Plaid before resetting.")
        if (vault.exists()) action("Reset unavailable vault",false) {
            header("Delete local keys?")
            back.isEnabled = true
            text("This permanently removes this phone’s Plaid keys for both views. Revoke connections in Plaid separately.")
            action("Delete local keys",false) {
                if (!busy.get()) try { vault.remove(); home() } catch (_: Exception) { home("Could not reset the vault.") }
            }
            action("Cancel",false) { home() }
        }
    }
    private fun authenticate(next: Task = Task.VIEW) {
        if (busy.get()) return home("Finishing the previous Plaid request. Try again shortly.")
        task = next
        val id = ++generation
        back.isEnabled = true
        header("Unlock with your screen lock")
        try {
            val manager = getSystemService(KeyguardManager::class.java)
            if (!manager.isDeviceSecure) return home("Set a PIN or password in Android Settings first.")
            if (SDK_INT < 30) {
                val intent = manager.createConfirmDeviceCredentialIntent("Mr. Finance","Unlock accounts") ?: return failed()
                legacy = true
                unlock.launch(intent)
                return
            }
            val cipher = vault.prepare(token != null)
            val signal = CancellationSignal()
            prompt = signal
            BiometricPrompt.Builder(this).setTitle("Unlock Mr. Finance")
                .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL).build()
                .authenticate(BiometricPrompt.CryptoObject(cipher),signal,mainExecutor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationError(code: Int, message: CharSequence) {
                            if (generation == id) home(message.toString())
                        }
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            if (generation != id) return
                            prompt = null
                            if (result.cryptoObject?.cipher !== cipher) return failed()
                            access(cipher)
                        }
                    })
        } catch (_: Exception) { legacy = false; failed() }
    }
    private fun explain(e: Exception) = when ((e as? PlaidFailure)?.reason) {
        "INVALID_API_KEYS","INVALID_CREDENTIALS" -> "Check your client ID and Production secret in Plaid."
        "MERCURY_UNAVAILABLE" -> "Mercury Transactions is unavailable for this project. Check Trial approval."
        "WRONG_BANK" -> "Choose Mercury in Plaid."
        "CHECK_CONNECTION" -> "Check your Plaid dashboard for an active connection before trying again."
        "PRODUCT_NOT_READY" -> "Plaid is preparing transactions. Refresh in a few minutes."
        "ITEM_LOGIN_REQUIRED","PENDING_EXPIRATION","PENDING_DISCONNECT" -> "Tap Manage accounts and sign in to Mercury again."
        "INVALID_FIELD","INVALID_CONFIGURATION","INVALID_ANDROID_PACKAGE_NAME" -> "Check the Android package and publish your Link settings in Plaid."
        "INVALID_ACCESS_TOKEN" -> "Your connection is invalid. Disconnect it in Plaid settings and reconnect."
        "INVALID_PRODUCT","PRODUCTS_NOT_SUPPORTED","ACCESS_NOT_GRANTED" -> "Check production access to Transactions in your Plaid dashboard."
        "LINKED" -> "Disconnect both views before deleting your keys."
        else -> "Could not finish the Plaid request. Check network access and your Plaid project."
    }

    private fun access(cipher: Cipher) {
        val id = ++generation
        val store = vault
        val raw = token
        token = null
        if (!busy.compareAndSet(false,true)) {
            raw?.fill(0)
            return home("A Plaid request is still running. Try again shortly.")
        }
        val session = try { store.open(cipher,raw) } catch (_: Exception) {
            busy.set(false)
            return failed()
        }
            finally { raw?.fill(0) }
        val work = task
        val edit=proposed
        proposed=null
        val view = book
        val publicToken = resultToken
        val institution = bank
        resultToken = ""
        bank = ""
        back.isEnabled = false
        header(if (work == Task.VIEW) "Opening accounts…" else "Checking Plaid…")
        pane.addView(ProgressBar(this))
        fun show(block: () -> Unit) = runOnUiThread {
            if (generation == id && !isDestroyed && !isFinishing) {
                back.isEnabled = true
                try { block() } catch (_: Exception) { linking = false; home("Could not open Plaid. Try again.") }
            }
        }
        Thread {
            var saved: Dashboard? = null
            try {
                val deadline = android.os.SystemClock.elapsedRealtime() + 90_000
                val api = Plaid(session.state, active = {
                    generation == id && android.os.SystemClock.elapsedRealtime() < deadline
                })
                val connected = api.connected(view)
                val savedLedger=Ledger.read(session.state,view)
                when (work) {
                    Task.SAVE -> {
                        val copy=checkNotNull(Dashboard.read(session.state,view))
                        checkNotNull(edit)
                        check(generation==id)
                        edit.save(session.state,view)
                        session.persist()
                        org.moqui.mobile.IssueReport.trace("D01")
                        show {
                            balances=copy.balances.orEmpty();undoLedger=savedLedger;ledger=edit
                            dashboard(copy.accounts,copy.rows,emptyList(),copy.label()+" · Saved locally")
                            org.moqui.mobile.IssueReport.trace("U01")
                        }
                        return@Thread
                    }
                    Task.RESET -> {
                        if (api.connected("Personal") || api.connected("Company")) throw PlaidFailure("LINKED")
                        store.remove()
                        show { home() }
                        return@Thread
                    }
                    Task.REMOVE -> {
                        if (connected) {
                            api.remove(view)
                            session.persist()
                        }
                        show { home(if (connected) "Disconnected." else "No connection for this view.") }
                        return@Thread
                    }
                    Task.LINK -> {
                        val linkToken = api.link(view)
                        if (!connected) session.persist()
                        show {
                            updating = connected
                            val config = LinkTokenConfiguration.Builder().token(linkToken).build()
                            val sdk = LinkSdk.createPlaidLinkSession(applicationContext,config)
                            linking = true
                            link.launch(sdk)
                        }
                        return@Thread
                    }
                    Task.FINISH -> api.exchange(view,publicToken,institution) { session.persist() }
                    Task.VIEW -> if (!connected) {
                        show {
                            header("Connect " + view)
                            text("Select Mercury. Sign in and choose your accounts. Use each login in only one view.")
                            action("Add account with Plaid") { authenticate(Task.LINK) }
                            action("Back",false) { home() }
                        }
                        return@Thread
                    }
                }
                if (work == Task.VIEW) {
                    org.moqui.mobile.IssueReport.trace("L00")
                    saved = try { Dashboard.read(session.state,view) }
                        catch (e: Exception) { org.moqui.mobile.IssueReport.trace("L02"); throw e }
                    org.moqui.mobile.IssueReport.trace("L01")
                    saved?.let { copy ->
                        show { balances=copy.balances.orEmpty(); ledger=savedLedger; dashboard(copy.accounts,copy.rows,emptyList(),copy.label() + " · Refreshing…") }
                    }
                }
                val accounts = api.accounts(view)
                val warnings = mutableListOf<String>()
                val rows = try { api.sync(view,accounts,saved) }
                    catch (e: Exception) { warnings.add(explain(e)); emptyList() }
                if (generation != id) return@Thread
                if (warnings.isEmpty()) {
                    try {
                        org.moqui.mobile.IssueReport.trace("W00")
                        Dashboard(System.currentTimeMillis(),accounts,rows).save(session.state,view)
                        session.persist()
                        org.moqui.mobile.IssueReport.trace("W01")
                    } catch (_: Exception) {
                        org.moqui.mobile.IssueReport.trace("W02")
                        warnings.add("Could not save this update for offline use.")
                    }
                } else if (saved != null) {
                    val previous = saved
                    show { dashboard(previous.accounts,previous.rows,warnings,previous.label()) }
                    return@Thread
                }
                val updated=Ledger.read(session.state,view)
                val history=Dashboard.read(session.state,view)?.balances.orEmpty()
                show { balances=history;ledger=updated;dashboard(accounts,rows,warnings) }
            } catch (e: Exception) {
                if(work==Task.SAVE) org.moqui.mobile.IssueReport.trace("D02")
                val message = if(work==Task.SAVE)"Could not confirm your local change. Unlock and verify it." else explain(e)
                val previous = saved
                show {
                    if (previous == null) home(message)
                    else dashboard(previous.accounts,previous.rows,listOf(message),previous.label() + " · Refresh unavailable")
                }
            } finally {
                session.close()
                busy.set(false)
            }
        }.start()
    }
    private var balances=emptyMap<String,Map<String,String>>()
    private var ledger=Ledger()
    private var month=java.time.YearMonth.now()
    private var currency="USD"
    private var tab="Home"
    private var filter=""
    private var reviewOnly=false
    private var undoLedger:Ledger?=null
    private var proposed:Ledger?=null
    private fun commit(change:(Ledger)->Unit) {
        if(busy.get()) { text("Refresh is still running. Try again shortly."); return }
        val next=ledger.copy(edits=ledger.edits.toMutableMap(),plans=ledger.plans.toMutableMap(),rules=ledger.rules.toMutableMap())
        change(next)
        proposed=next
        org.moqui.mobile.IssueReport.trace("I00")
        authenticate(Task.SAVE)
    }
    private fun input(hintText:String,initial:String="",lines:Int=1)=EditText(this).apply {
        hint=hintText
        contentDescription=hintText
        setText(initial)
        isSaveEnabled=false
        setMinLines(lines)
        setSingleLine(lines==1)
        inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            (if(lines>1) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
        imeOptions=android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        pane.addView(this)
    }
    private fun dashboard(accounts:List<Account>,rows:List<Entry>,missing:List<String>,status:String="") {
        armLock()
        header("$book · $tab")
        if(status.isNotEmpty())text(status,14,teal,true)
        missing.forEach { text(it) }
        fun redraw()=dashboard(accounts,rows,missing,status)
        val currencies=rows.mapNotNull { it.amount.substringAfter(" ","").takeIf { c -> c.isNotBlank() } }.distinct()
        if (currencies.isNotEmpty() && currency !in currencies) currency=currencies.first()
        val subset=rows.filter { it.at.startsWith("$month-") && it.amount.substringAfter(" ","")==currency }
        val summary=ledger.calculate(rows,month,currency)
        val key="$month $currency"
        val plan=ledger.plans[key]
        val zero=java.math.BigDecimal.ZERO
        val assigned=plan?.limits?.values?.fold(zero,java.math.BigDecimal::add)?:zero
        val nav=HorizontalScrollView(this)
        val tabs=LinearLayout(this)
        for(name in listOf("Home","Transactions","Budget","Cash flow","Accounts")){
            tabs.addView(Button(this,null,android.R.attr.borderlessButtonStyle).apply{
                setText(name);isAllCaps=false;setTextColor(if(name==tab) teal else ink)
                setOnClickListener { tab=name;filter="";reviewOnly=false;redraw() }
            })
        }
        nav.addView(tabs);pane.addView(nav)
        if(tab!="Accounts"){
            val line=LinearLayout(this)
            fun navButton(label:String,run:()->Unit) {
                line.addView(Button(this).apply { setText(label);setOnClickListener { run();redraw() } },LinearLayout.LayoutParams(0,-2,1f))
            }
            navButton("‹"){month=month.minusMonths(1)}
            navButton(currency){if(currencies.isNotEmpty())currency=currencies[(currencies.indexOf(currency)+1)%currencies.size]}
            navButton("›"){month=month.plusMonths(1)}
            pane.addView(line)
            text("$month · $currency",18,ink,true)
            if(subset.isEmpty())text("No available transactions for this period.")
        }
        fun transactions(category:String="",review:Boolean=false){
            tab="Transactions";filter=category;reviewOnly=review;redraw()
        }
        when(tab){
            "Home","Cash flow" -> {
                text("Posted cash flow",15)
                text("${summary.income-summary.spent} $currency",30,teal,true)
                text("Income ${summary.income}   ·   Spending ${summary.spent}")
                text("Net pending spend ${summary.pending} · excluded from totals")
                text("Unreviewed credits count as income. Categorize refunds to offset spending.",14)
                if(plan!=null)text("Budget remaining ${assigned-summary.spent}")
                else action("Create a budget",false){tab="Budget";redraw()}
                action("Review ${summary.review} transactions"){transactions(review=true)}
                for((name,value) in summary.spending)action("$name  ·  $value",false){transactions(name)}
                action("See all transactions",false){transactions()}
                if(tab=="Cash flow"){
                    text("Monthly comparisons · posted only",17,ink,true)
                    for(i in 0L..5L){
                        val m=month.minusMonths(i)
                        if(rows.none{it.at.startsWith("$m-")&&it.status=="Posted"&&it.amount.endsWith(" $currency")}){
                            text("$m  ·  No posted records",14); continue
                        }
                        val totals=ledger.calculate(rows,m,currency)
                        action("$m  ·  Net ${totals.income-totals.spent}",false){month=m;transactions()}
                        text("Income ${totals.income}  ·  Spent ${totals.spent}",14)
                    }
                }
                val repeated=rows.filter { it.status=="Posted" && it.amount.endsWith(" $currency") && it.amount.startsWith("-") && ledger.choice(it)?.excluded!=true }
                    .groupBy { it.name }.filter { (name,items)->name.isNotBlank() && items.map{it.at.take(7)}.distinct().size>=3 }
                if(repeated.isNotEmpty())text("Possible recurring charges · verify dates",17,ink,true)
                repeated.keys.take(8).forEach { name->action(name,false){transactions(name)} }
            }
            "Transactions" -> {
                val query=input("Merchant, account or category",filter)
                action("Search",false){filter=query.text.toString().trim();redraw()}
                action(if(reviewOnly)"Show all" else "Needs review",false){reviewOnly=!reviewOnly;redraw()}
                val visible=subset.filter { r->
                    val d=ledger.choice(r)
                    (!reviewOnly || d==null && r.status=="Posted") &&
                        listOf(r.name,r.account,d?.category?:"Uncategorized",d?.split.orEmpty(),r.status).any { it.contains(filter,true) }
                }.sortedBy { ledger.choice(it)!=null }
                fun page(start:Int){
                    for(r in visible.drop(start).take(40)){
                        val old=ledger.choice(r)
                        action(r.name+" · "+r.amount,false){
                            val id=r.id ?: return@action text("Refresh once to enable edits.").let{}
                            header(r.name);text(r.amount+" · "+r.at+" · "+r.status)
                            val category=input("Category or Income",old?.category.orEmpty())
                            val note=input("Note",old?.note.orEmpty())
                            val split=input("Second category (optional)",old?.split.orEmpty())
                            val part=input("Amount for second category",old?.portion?.toPlainString().orEmpty())
                            val exclude=CheckBox(this).apply { setText("Transfer or excluded");isChecked=old?.excluded==true }
                            pane.addView(exclude)
                            action("Save decision") save@{
                                val name=category.text.toString().trim()
                                val second=split.text.toString().trim()
                                val amount=part.text.toString().toBigDecimalOrNull()?:zero
                                if((name.isBlank() && !exclude.isChecked) || (second.isNotBlank() &&
                                    (amount<=zero || amount>=r.amount.substringBefore(" ").toBigDecimal().abs() || name=="Income"))){
                                    text("Check category and split amount.");return@save
                                }
                                commit { it.edits[id]=Decision(name,note.text.toString(),exclude.isChecked,second,amount) }
                            }
                            if(r.name.isNotBlank()){
                                val count=rows.count { it.name.equals(r.name,true) && it.id !in ledger.edits }
                                action("Apply category to $count unedited matches and future matches",false){
                                    val name=category.text.toString().trim()
                                    if(name.isNotEmpty())commit { it.rules[r.name.lowercase()]=name }
                                }
                            }
                            action("Back",false){redraw()}
                        }
                        text(r.at+" · "+r.account+" · "+r.status+" · "+(if(old?.excluded==true)"Excluded" else old?.category?:"Review"),14)
                    }
                    if(visible.size>start+40)action("Show more",false){pane.removeViewAt(pane.childCount-1);page(start+40)}
                }
                page(0)
            }
            "Budget" -> {
                val prior=ledger.plans["${month.minusMonths(1)} $currency"]
                val income=input("Expected income",plan?.income?.toPlainString().orEmpty())
                val goals=input("Goal contributions",plan?.goals?.toPlainString()?:"0")
                text("One category per line, for example Groceries = 400")
                fun lines(p:Plan?)=p?.limits?.entries?.joinToString("\n"){"${it.key} = ${it.value}"}.orEmpty()
                val limits=input("Category = amount",lines(plan),4)
                if(prior!=null)action("Copy prior month",false){
                    limits.setText(lines(prior));income.setText(prior.income.toPlainString());goals.setText(prior.goals.toPlainString())
                }
                plan?.limits?.forEach{(name,limit)->text("$name · ${limit-(summary.spending[name]?:zero)} of $limit left")}
                action("Preview budget"){
                    val next=runCatching{
                        val data=linkedMapOf<String,java.math.BigDecimal>()
                        for(line in limits.text.lines().filter{it.isNotBlank()}){
                            val name=line.substringBefore('=').trim()
                            val amount=line.substringAfter('=').trim().toBigDecimal()
                            require('=' in line && name.isNotBlank() && name !in data && amount>=zero)
                            data[name]=amount
                        }
                        Plan(income.text.toString().toBigDecimal(),data,goals.text.toString().toBigDecimal()).also{
                            require(it.income>=zero && it.goals>=zero)
                        }
                    }.getOrNull()
                    if(next==null)text("Check amounts and duplicate categories.")
                    else {
                        val left=next.income-next.goals-next.limits.values.fold(zero,java.math.BigDecimal::add)
                        header("Review $key");text("Left to assign $left",22,teal,true)
                        next.limits.forEach{(name,value)->text("$name · $value")}
                        action("Save budget"){commit{it.plans[key]=next}}
                        action("Cancel",false){redraw()}
                    }
                }
            }
            "Accounts" -> {
                text("Linked net worth",18,ink,true)
                val net=Dashboard.net(accounts)
                if(net==null)text("Refresh to check balances and account types. Totals unavailable.")
                else net.forEach{(unit,total)->text("$total $unit",25,teal,true)}
                if(balances.isNotEmpty()){
                    text("Last complete balance each month",15,ink,true)
                    balances.toSortedMap(reverseOrder()).forEach{(date,units)->
                        units.forEach{(unit,total)->text("$date   ·   $total $unit",14)}
                    }
                }
                for(a in accounts){text(a.title,15,teal,true);text(a.balance,23,ink,true)}
                action("Add or manage accounts",false){authenticate(Task.LINK)}
            }
        }
        undoLedger?.let { old->action("Undo last change",false){ proposed=old;authenticate(Task.SAVE) } }
        if(!status.endsWith("Refreshing…"))action("Refresh",false){authenticate()}
        action("Lock",false){home()}
    }
}
