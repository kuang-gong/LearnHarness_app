package com.kkgosu.reasoned.fragments

import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.kkgosu.reasoned.R
import com.kkgosu.reasoned.ReasonedApplication
import com.kkgosu.reasoned.api.ChatGptAuth
import com.kkgosu.reasoned.api.Connections
import com.kkgosu.reasoned.api.ProviderFailure
import com.kkgosu.reasoned.api.Providers
import com.kkgosu.reasoned.api.WireProvider
import com.kkgosu.reasoned.controllers.ProbeTarget
import com.kkgosu.reasoned.fragments.tablet.TabletFragment
import com.kkgosu.reasoned.model.ChatGptStatus
import com.kkgosu.reasoned.ui.ChoiceBottomSheet
import com.kkgosu.reasoned.ui.adapters.rowLabel
import com.kkgosu.reasoned.ui.adapters.TextListAdapter
import com.kkgosu.reasoned.ui.showModelPicker
import com.kkgosu.reasoned.ui.text.runtimeError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.grishka.appkit.Nav
import me.grishka.appkit.fragments.ToolbarFragment

class ProviderSettingsFragment : ToolbarFragment(R.layout.fragment_shell) {
    private var pageView: View? = null
    private var scope: CoroutineScope? = null
    private var dialog: Dialog? = null
    private var pendingPlan = false
    private val probeOnly get() = arguments?.getBoolean("probe") == true
    private val tabletRoute get() = arguments?.getString("tabletRoute")
        ?.takeIf { probeOnly && (it == "plan" || it == "api") }
    private var tabletModel: Pair<String, String>? = null
    private var lostPlan = false
    private var returnButton: Button? = null

    private fun tablet() = if (tabletRoute == null) null else
        fragmentManager.fragments.filterIsInstance<TabletFragment>().lastOrNull()

    private fun selectedModel(target: String) =
        tabletModel?.takeIf { it.first == target }?.second ?: app.savedModel(target)

    // The settings page can preview a different route without changing the saved default.
    private fun initialConnection(): String {
        val saved = app.savedConnection()
        when (tabletRoute) {
            "api" -> return app.customConnection() ?: saved.takeIf(Connections::custom)
                ?: Connections.key(Connections.CUSTOM)
            "plan" -> return saved.takeIf(Connections::isPlan) ?: app.chatGpt.state.value.active
        }
        if (!probeOnly || Connections.isPlan(saved) || Connections.custom(saved)) return saved
        return Connections.key(Connections.CUSTOM)
    }
    private lateinit var app: ReasonedApplication
    private val preferences get() = app.providerPreferences
    private var connection = Connections.key("openai")

    override fun onCreateContentView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        app = inflater.context.applicationContext as ReasonedApplication
        setTitle(when (tabletRoute) {
            "plan" -> R.string.chatgpt_use_plan
            "api" -> R.string.provider_custom
            else -> R.string.settings_providers
        })
        val views = inflater.inflate(R.layout.fragment_runtime_setup, container, false)
        pageView = views
        pendingPlan = tabletRoute != "api" &&
            (savedInstanceState?.getBoolean("pendingPlan") == true || app.chatGpt.state.value.busy)
        // A restored screen cannot resume the browser callback after process death.
        lostPlan = tabletRoute == "plan" && app.chatGpt.state.value.let {
            !it.busy && it.error.isEmpty() && it.signedIn.isEmpty() &&
                (pendingPlan || savedInstanceState?.getBoolean("lostPlan") == true)
        }
        if (probeOnly) {
            views.findViewById<TextView>(R.id.provider_intro).setText(when (tabletRoute) {
                "plan" -> R.string.tablet_plan_intro
                "api" -> R.string.tablet_api_intro
                else -> R.string.probe_setup_intro
            })
            views.findViewById<View>(R.id.research_settings_group).visibility = View.GONE
            val address = views.findViewById<View>(R.id.runtime_custom_fields)
            val column = address.parent as ViewGroup
            val keyFields = views.findViewById<View>(R.id.runtime_api_fields)
            column.removeView(address)
            column.addView(address, column.indexOfChild(keyFields))
            if (tabletRoute != null) {
                // A direct settings route has one action below the model, not a provider picker.
                column.removeView(views.findViewById<View>(R.id.runtime_provider))
                val space = resources.getDimensionPixelSize(R.dimen.space_16)
                val useButton = Button(views.context).apply { id = R.id.runtime_provider }
                column.addView(useButton, column.indexOfChild(views.findViewById<View>(R.id.runtime_setup_status)),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                        .apply { setMargins(space, space, space, 0) })
                if (tabletRoute == "plan") {
                    val fields = views.findViewById<LinearLayout>(R.id.runtime_chatgpt_fields)
                    val signIn = fields.findViewById<Button>(R.id.runtime_chatgpt_sign_in)
                    returnButton = Button(views.context, null, 0, R.style.Widget_Harness_Button_Secondary).apply {
                        setText(R.string.tablet_return_connection)
                        setOnClickListener { Nav.finish(this@ProviderSettingsFragment) }
                        fields.addView(this, fields.indexOfChild(signIn) + 1,
                            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                                .apply { setMargins(space, space / 2, space, 0) })
                    }
                }
            }
        }
        val key = views.findViewById<EditText>(R.id.runtime_key)
        val customUrl = views.findViewById<EditText>(R.id.runtime_custom_url)
        val keyless = views.findViewById<CheckBox>(R.id.runtime_custom_keyless)

        views.findViewById<Button>(R.id.runtime_provider).setOnClickListener {
            if (tabletRoute == null) chooseProvider() else useTabletConnection(views)
        }
        views.findViewById<Button>(R.id.runtime_model).setOnClickListener { chooseModel() }
        views.findViewById<Button>(R.id.runtime_chatgpt_retry).setOnClickListener {
            if (app.chatGpt.state.value.waitingForBrowser) startSignIn(retry = true)
        }
        views.findViewById<Button>(R.id.runtime_chatgpt_sign_in).setOnClickListener {
            val state = app.chatGpt.state.value
            when {
                state.busy -> app.chatGpt.cancelSignIn()
                pendingPlan && state.error.isNotEmpty() -> startSignIn(retry = true)
                else -> startSignIn(if (tabletRoute == "plan") planAccount(state)?.id else state.active.ifBlank { null })
            }
        }
        views.findViewById<Button>(R.id.runtime_chatgpt_add).setOnClickListener {
            startSignIn()
        }
        views.findViewById<Button>(R.id.runtime_chatgpt_account).setOnClickListener {
            val accounts = app.chatGpt.state.value.accounts
            if (accounts.isNotEmpty()) dialog =
                AlertDialog.Builder(views.context).setTitle(R.string.chatgpt_accounts)
                    .setView(TextListAdapter(accounts.map { it.label }, onClick = { index ->
                        dialog?.dismiss()
                        val account = accounts[index]
                        if (account.connected) chooseConnection(account.id)
                        else {
                            // Registration can precede a failed token exchange. Keep billing unchanged.
                            startSignIn(account.id)
                        }
                    }).createView(views.context))
                    .setOnDismissListener { dialog = null }.show()
        }
        views.findViewById<Button>(R.id.runtime_chatgpt_usage)
            .setOnClickListener { ChatGptAuth.openUsage(activity) }
        views.findViewById<Button>(R.id.chatgpt_sign_out).setOnClickListener {
            val account = if (tabletRoute == "plan") connection else app.chatGpt.state.value.active
            action {
                app.runtime.stop().join(); app.extraction.stop()?.join()
                val confirmed = app.chatGpt.signOut(account)
                app.modelCatalog.forget(account)
                tablet()?.testedAt = 0L
                status(if (confirmed) R.string.chatgpt_signed_out else R.string.chatgpt_revocation_unconfirmed)
            }
        }
        views.findViewById<Button>(R.id.chatgpt_reset).setOnClickListener {
            dialog = AlertDialog.Builder(views.context).setTitle(R.string.chatgpt_reset)
                .setMessage(if (tabletRoute == "plan") R.string.tablet_plan_reset_warning else R.string.chatgpt_reset_warning)
                .setNegativeButton(R.string.dialog_cancel, null)
                .setPositiveButton(R.string.chatgpt_reset) { _, _ ->
                    action {
                        app.runtime.stop().join(); app.extraction.stop()?.join()
                        val connections = app.chatGpt.state.value.accounts.map { it.id }
                        app.chatGpt.resetLocal()
                        connections.forEach(app.modelCatalog::forget)
                        tablet()?.testedAt = 0L
                        status(R.string.chatgpt_revocation_unconfirmed)
                    }
                }.setOnDismissListener { dialog = null }.show()
        }
        views.findViewById<Button>(R.id.runtime_save_key).setOnClickListener {
            val value = key.text.toString().trim()
            if (tabletRoute == "api" && !savedAddressMatches(views)) return@setOnClickListener
            val config = runCatching { app.providerConfig(connection) }
            if (config.isFailure) {
                views.findViewById<TextView>(R.id.runtime_setup_status).apply {
                    visibility = View.VISIBLE
                    text = context.runtimeError(
                        (config.exceptionOrNull() as? ProviderFailure)?.reason ?: "provider_unavailable"
                    )
                }
                return@setOnClickListener
            }
            val provider = config.getOrNull()
            if (provider == null || Connections.isPlan(connection)) return@setOnClickListener
            if (value.isEmpty() && provider.id != Connections.CUSTOM) {
                key.error = key.context.getString(R.string.runtime_key_invalid); return@setOnClickListener
            }
            if (probeOnly && (provider.baseUrl != customUrl.text.toString().trim().trimEnd('/') ||
                    keyless.isChecked != provider.keyless)) {
                customUrl.error = getString(R.string.probe_save_address)
                customUrl.requestFocus()
                return@setOnClickListener
            }
            if (probeOnly && value.isEmpty()) {
                key.error = getString(R.string.runtime_key_hint)
                return@setOnClickListener
            }
            val minimum = if (provider.id == Connections.CUSTOM) 1 else 16
            if (value.isNotEmpty() && (value.length !in minimum..512 || value.any { it.code !in 33..126 })) {
                key.error = key.context.getString(when {
                    tabletRoute == "api" -> R.string.tablet_invalid_key
                    provider.id == Connections.CUSTOM -> R.string.runtime_custom_key_invalid
                    else -> R.string.runtime_key_invalid
                })
                return@setOnClickListener
            }
            action {
                app.extraction.stop()?.join()
                withContext(Dispatchers.IO) {
                    val store = app.credentialStore(provider.credentialId)
                    if (value.isEmpty()) store.forget() else store.save(value)
                    app.modelCatalog.forget(connection)
                }
                key.text.clear()
                tablet()?.testedAt = 0L
                if (tabletRoute == "api") status(0)
                updateKeyStatus()
                render(views)
            }
        }
        views.findViewById<Button>(R.id.runtime_forget_key).setOnClickListener {
            if (tabletRoute == "api" && !savedAddressMatches(views)) return@setOnClickListener
            val provider = runCatching { app.providerConfig(connection) }.getOrNull()
                ?: return@setOnClickListener
            action {
                app.runtime.stop().join(); app.extraction.stop()?.join()
                withContext(Dispatchers.IO) {
                    app.credentialStore(provider.credentialId).forget()
                    app.modelCatalog.forget(connection)
                }
                key.text.clear()
                tablet()?.testedAt = 0L
                if (tabletRoute == "api") status(0)
                updateKeyStatus()
                render(views)
            }
        }
        views.findViewById<Button>(R.id.runtime_custom_save).setOnClickListener {
            val url = customUrl.text.toString().trim().trimEnd('/')
            if (probeOnly && !ProbeTarget.validEndpoint(url)) {
                customUrl.error = getString(R.string.probe_bad_url)
                return@setOnClickListener
            }
            if (!Connections.customUrl(url)) {
                customUrl.error = customUrl.context.getString(R.string.provider_custom_invalid); return@setOnClickListener
            }
            val previous = runCatching { app.providerConfig(connection)?.baseUrl }.getOrNull()
            val withoutKey = keyless.isChecked
            val tabletApi = tabletRoute == "api"
            action {
                val next = withContext(Dispatchers.IO) {
                    // A legacy unpinned custom default otherwise follows the most recently edited URL.
                    if (tabletApi && preferences.getString("connection", null) == Connections.key(Connections.CUSTOM)) {
                        app.customConnection()?.let { app.saveConnection(it) }
                    }
                    app.saveCustomEndpoint(url, withoutKey).also {
                        if (tabletApi) app.modelCatalog.forget(it)
                    }
                }
                tablet()?.testedAt = 0L
                if ((tabletApi && withoutKey) ||
                    (previous != null && Connections.endpointId(previous) != Connections.endpointId(url))) {
                    // The field belongs to the previous endpoint; never save it for the new one.
                    key.text.clear()
                }
                customUrl.clearFocus()
                if (tabletApi) customUrl.error = null
                // A key typed here belongs to this newly saved endpoint, so keep it.
                chooseConnection(next, clearKey = false)
                status(R.string.provider_custom_saved)
                render(views)
            }
        }
        val searchKey = views.findViewById<EditText>(R.id.research_key)
        views.findViewById<Button>(R.id.research_save_key).setOnClickListener {
            val value = searchKey.text.toString().trim()
            if (value.length !in 16..512 || value.any { it.code !in 33..126 }) searchKey.error =
                searchKey.context.getString(R.string.runtime_key_invalid)
            else action {
                app.runtime.stop().join()
                withContext(Dispatchers.IO) { app.searchCredentials.save(value) }
                searchKey.text.clear()
                views.findViewById<TextView>(R.id.research_key_status).setText(R.string.research_key_saved)
                render(views)
            }
        }
        views.findViewById<Button>(R.id.research_forget_key).setOnClickListener {
            action {
                app.runtime.stop().join()
                withContext(Dispatchers.IO) { app.searchCredentials.forget() }
                searchKey.text.clear()
                views.findViewById<TextView>(R.id.research_key_status).setText(R.string.research_key_absent)
                render(views)
            }
        }
        connection = initialConnection()
        if (tabletRoute != null && savedInstanceState != null) {
            if (tabletRoute == "plan") savedInstanceState.getString("tabletAccount")?.let { connection = it }
            savedInstanceState.getString("tabletModel")?.let { model ->
                if (savedInstanceState.getString("tabletTarget") == connection) tabletModel = connection to model
            }
        }
        render(views)
        return views
    }

    private fun planAccount(state: ChatGptStatus) =
        state.accounts.find { tabletRoute == "plan" && it.id == connection }
            ?: state.accounts.find { it.id == state.active } ?: state.accounts.firstOrNull()

    private fun startSignIn(account: String? = null, retry: Boolean = false) {
        if (tabletRoute == "plan") {
            lostPlan = false
            status(0)
            // Older installations resolve the default via the active account, which OAuth updates.
            if (!preferences.contains("connection") && preferences.getBoolean("chatgpt", false)) {
                try {
                    app.saveConnection(app.savedConnection())
                } catch (_: Exception) {
                    status(R.string.runtime_storage_error)
                    return
                }
            }
        }
        pendingPlan = true
        if (retry) app.chatGpt.retrySignIn() else app.chatGpt.signIn(account)
    }

    private fun savedAddressMatches(views: View): Boolean {
        val url = views.findViewById<EditText>(R.id.runtime_custom_url)
        val value = url.text.toString().trim().trimEnd('/')
        val config = runCatching { app.providerConfig(connection) }.getOrNull()
        if (config == null || !ProbeTarget.validEndpoint(value) || config.baseUrl != value ||
            config.keyless != views.findViewById<CheckBox>(R.id.runtime_custom_keyless).isChecked ||
            Connections.customId(connection) != Connections.endpointId(value)) {
            url.error = getString(R.string.probe_save_address)
            url.requestFocus()
            return false
        }
        return true
    }

    private fun useTabletConnection(views: View) = action {
        val target = connection
        val model = selectedModel(target)
        if (!WireProvider.MODEL_ID.matches(model) || model.startsWith("sk-")) {
            status(R.string.tablet_invalid_model)
            return@action
        }
        if (tabletRoute == "api") {
            if (!savedAddressMatches(views)) return@action
            val provider = app.providerConfig(target) ?: return@action
            val key = views.findViewById<EditText>(R.id.runtime_key)
            if (!provider.keyless) {
                val saved = withContext(Dispatchers.IO) { app.credentialStore(provider.credentialId).hasSavedKey() }
                if (connection != target || !savedAddressMatches(views)) return@action
                if (!saved || key.text.isNotEmpty()) {
                    key.error = getString(R.string.tablet_save_key_first)
                    key.requestFocus()
                    return@action
                }
            }
        } else {
            val state = app.chatGpt.state.value
            val account = planAccount(state)
            if (state.busy || account == null || account.id != target || !account.connected ||
                !account.plan || (account.expired && !account.canRefresh)) {
                status(R.string.tablet_plan_authorize)
                return@action
            }
            app.chatGpt.select(target)
        }
        if (connection != target || selectedModel(target) != model) return@action
        app.saveConnection(target, model)
        tabletModel = null
        val workspace = tablet()
        if (workspace != null) {
            workspace.testedAt = 0L
            workspace.returnToStudy = true
            Nav.finish(this@ProviderSettingsFragment)
        } else {
            render(views)
            status(R.string.tablet_connection_saved)
        }
    }

    /** ChatGPT plan needs a real account id, so an empty account list starts sign-in first. */
    private fun chooseConnection(next: String, clearKey: Boolean = true) {
        if (Connections.isPlan(next) && next.isBlank()) return
        if (pendingPlan && app.chatGpt.state.value.busy) app.chatGpt.cancelSignIn()
        pendingPlan = false
        lostPlan = false
        connection = next
        status(0)
        updateKeyStatus()
        // A key typed for the previous provider must never be submitted for the next one. Saving
        // an endpoint that keeps the same server is not a provider switch, so its typed key stays.
        if (clearKey) pageView?.findViewById<EditText>(R.id.runtime_key)?.text?.clear()
        pageView?.findViewById<EditText>(R.id.runtime_custom_url)?.apply {
            text.clear(); clearFocus()
        }
        if (tabletRoute != null) {
            // Account and endpoint choices are previews until the learner applies a model.
            pageView?.let(::render)
            return
        }
        if (Connections.isPlan(next)) {
            scope?.launch {
                try {
                    // Choosing an account must change the account that will be charged.
                    app.chatGpt.select(next)
                    // Do not overwrite a provider chosen while the account switch was in flight.
                    if (connection == next) app.saveConnection(next)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    status(R.string.runtime_storage_error)
                    return@launch
                }
                if (connection == next) pageView?.let(::render)
            }
        } else {
            app.saveConnection(next)
            pageView?.let(::render)
        }
    }

    private fun chooseProvider() = action {
        val views = pageView ?: return@action
        val context = views.context
        val state = app.chatGpt.state.value
        val plan = state.accounts.firstOrNull { it.id == state.active } ?: state.accounts.firstOrNull()
        val custom = app.customConnection()
        val entries = mutableListOf<Pair<String, CharSequence>>()
        entries += plan?.id.orEmpty() to context.rowLabel(
            getString(R.string.chatgpt_use_plan),
            when {
                plan?.expired == true -> getString(R.string.provider_account_expired)
                plan?.connected == true && plan.plan -> getString(R.string.provider_account_connected)
                else -> ""
            }
        )
        entries += (custom ?: Connections.key(Connections.CUSTOM)) to
            if (custom == null) getString(R.string.provider_custom) else app.providerLabel(custom)
        val providers = if (probeOnly) emptyList() else Providers.all()
        val saved = withContext(Dispatchers.IO) {
            providers.filter { app.credentialStore(it.credentialId).hasSavedKey() }.mapTo(hashSetOf()) { it.id }
        }
        if (pageView !== views || dialog?.isShowing == true) return@action
        for (provider in providers.sortedByDescending { it.id in saved }) {
            entries += Connections.key(provider.id) to context.rowLabel(
                provider.label,
                if (provider.id in saved) getString(R.string.provider_key_present) else ""
            )
        }
        dialog = ChoiceBottomSheet(
            context, R.string.provider_choose, entries.map { it.second },
            if (pendingPlan) 0 else entries.indexOfFirst { it.first.isNotEmpty() && it.first == connection },
            onConfirm = { index ->
                val picked = entries[index].first
                val current = app.chatGpt.state.value
                when {
                    index == 0 && current.waitingForBrowser -> app.chatGpt.retrySignIn()
                    index == 0 && current.busy -> render(views)
                    index == 0 && pendingPlan && current.error.isNotEmpty() -> app.chatGpt.retrySignIn()
                    index == 0 && (picked.isEmpty() || plan?.connected != true) -> {
                        pendingPlan = true
                        status(0)
                        app.chatGpt.signIn(picked.ifBlank { null })
                    }
                    else -> chooseConnection(picked)
                }
            }
        ).apply {
            setOnDismissListener { if (dialog === it) dialog = null }
            show()
        }
    }

    private fun chooseModel() {
        val views = pageView ?: return
        val target = connection
        if (dialog?.isShowing == true) return
        if (tabletRoute == "api" && !savedAddressMatches(views)) return
        dialog = views.context.showModelPicker(
            scope ?: return, target, selectedModel(target),
            onConfirm = { if (connection == target) saveModel(target, it) },
            onDismiss = { if (dialog === it) dialog = null },
            onManual = { sheet -> manualModel(target, sheet) }
        )
    }

    private fun manualModel(target: String, sheet: ChoiceBottomSheet): Dialog {
        val body = layoutInflater.inflate(R.layout.dialog_session_name, null)
        val input = body.findViewById<EditText>(R.id.session_name).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            hint = context.getString(R.string.runtime_model_hint)
            setText(selectedModel(target))
        }
        return AlertDialog.Builder(input.context).setTitle(R.string.provider_model_manual)
            .setView(body)
            .setPositiveButton(R.string.dialog_ok, null)
            .setNegativeButton(R.string.dialog_cancel, null)
            .create().apply {
                window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                show()
                getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val value = input.text.toString().trim()
                    if (!WireProvider.MODEL_ID.matches(value) || value.startsWith("sk-")) {
                        input.error = input.context.getString(
                            if (tabletRoute != null) R.string.tablet_invalid_model else R.string.runtime_model_invalid
                        )
                    } else if (connection == target) {
                        dismiss()
                        sheet.dismiss()
                        saveModel(target, value)
                    }
                }
            }
    }

    private fun saveModel(target: String, model: String) {
        if (tabletRoute != null) {
            if (!WireProvider.MODEL_ID.matches(model) || model.startsWith("sk-")) {
                status(R.string.tablet_invalid_model)
                return
            }
            tabletModel = target to model
            status(0)
            pageView?.let(::render)
            return
        }
        scope?.launch {
            try {
                withContext(Dispatchers.IO) { app.saveConnection(target, model) }
                if (connection == target) {
                    status(R.string.settings_saved)
                    pageView?.let(::render)
                }
            } catch (_: Exception) {
                status(R.string.runtime_storage_error)
            }
        }
    }

    private fun action(block: suspend () -> Unit) {
        scope?.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status(
                    R.string.runtime_storage_error
                )
            }
        }
    }

    private fun updateKeyStatus() {
        val label = pageView?.findViewById<TextView>(R.id.runtime_key_status) ?: return
        val target = connection
        label.visibility = View.GONE
        if (Connections.isPlan(target)) return
        val provider = runCatching { app.providerConfig(target) }.getOrNull() ?: return
        if (provider.keyless) return
        action {
            val saved = withContext(Dispatchers.IO) { app.credentialStore(provider.credentialId).hasSavedKey() }
            if (connection == target) {
                label.setText(if (saved) R.string.runtime_key_saved else R.string.runtime_key_absent)
                label.visibility = View.VISIBLE
            }
        }
    }

    private fun status(resource: Int) {
        pageView?.findViewById<TextView>(R.id.runtime_setup_status)?.apply {
            visibility = if (resource == 0) View.GONE else View.VISIBLE
            text = when {
                resource == 0 -> ""
                tabletRoute != null && resource == R.string.runtime_storage_error -> getString(R.string.tablet_storage_error)
                tabletRoute == "plan" && resource == R.string.chatgpt_revocation_unconfirmed ->
                    getString(R.string.tablet_revocation_unconfirmed)
                else -> context.getText(resource)
            }
        }
    }

    private fun render(views: View) {
        val state = app.chatGpt.state.value
        val tabletPlan = tabletRoute == "plan"
        val account = if (tabletPlan) planAccount(state) else null
        if (account != null) connection = account.id
        // A first login has no billable account yet. Show the plan UI without saving it.
        val usePlan = tabletPlan || pendingPlan || Connections.isPlan(connection)
        val provider = runCatching { app.providerConfig(connection) }.getOrNull()
        views.findViewById<Button>(R.id.runtime_provider).text =
            views.context.getString(R.string.provider_selected, app.providerLabel(connection))
        val docs = provider?.docs
        views.findViewById<TextView>(R.id.runtime_provider_docs).apply {
            visibility = if (usePlan || docs == null) View.GONE else View.VISIBLE
            if (docs != null) setOnClickListener {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(docs))) }
            }
        }
        views.findViewById<View>(R.id.runtime_chatgpt_fields).visibility =
            if (usePlan) View.VISIBLE else View.GONE
        views.findViewById<View>(R.id.runtime_chatgpt_actions).visibility =
            if (usePlan) View.VISIBLE else View.GONE
        views.findViewById<View>(R.id.runtime_api_fields).visibility =
            if (usePlan) View.GONE else View.VISIBLE
        val custom = !usePlan && Connections.providerId(connection) == Connections.CUSTOM
        views.findViewById<View>(R.id.runtime_custom_fields).visibility =
            if (custom) View.VISIBLE else View.GONE
        views.findViewById<TextView>(R.id.runtime_key_label).text =
            views.context.getString(R.string.provider_key_label, app.providerLabel(connection))
        views.findViewById<TextView>(R.id.runtime_key_note).setText(
            if (custom && provider?.keyless == true) R.string.provider_key_optional
            else R.string.provider_key_note
        )
        val url = views.findViewById<EditText>(R.id.runtime_custom_url)
        if (!url.hasFocus()) url.setText(provider?.baseUrl.orEmpty())
        views.findViewById<CheckBox>(R.id.runtime_custom_keyless).isChecked = provider?.keyless == true
        val model = selectedModel(connection)
        views.findViewById<Button>(R.id.runtime_model).text = when {
            model.isEmpty() -> views.context.getString(R.string.provider_model_none)
            else -> app.modelCatalog.model(connection, model)?.name ?: model
        }
        if (probeOnly) {
            val pending = !usePlan && !Connections.custom(connection)
            if (pending) views.findViewById<Button>(R.id.runtime_provider).setText(R.string.probe_choose_connection)
            if ((pending && tabletRoute != "api") || provider?.keyless == true)
                views.findViewById<View>(R.id.runtime_api_fields).visibility = View.GONE
            views.findViewById<Button>(R.id.runtime_model).isEnabled = !pending
        }
        val needsPlan = tabletPlan && (account == null || !account.connected || !account.plan ||
            (account.expired && !account.canRefresh) || state.busy)
        val modelVisibility = if (pendingPlan || needsPlan) View.GONE else View.VISIBLE
        views.findViewById<View>(R.id.runtime_model_label).visibility = modelVisibility
        views.findViewById<View>(R.id.runtime_model).visibility = modelVisibility
        views.findViewById<View>(R.id.runtime_model_note).visibility = modelVisibility
        if (pendingPlan) {
            views.findViewById<Button>(R.id.runtime_provider).setText(
                if (state.error.isEmpty()) R.string.chatgpt_setup_pending else R.string.chatgpt_setup_failed
            )
            views.findViewById<View>(R.id.runtime_chatgpt_actions).visibility = View.GONE
        }
        if (tabletRoute != null) {
            val applied = model.isNotBlank() && app.savedConnection() == connection && app.savedModel(connection) == model
            views.findViewById<Button>(R.id.runtime_provider).apply {
                visibility = modelVisibility
                isEnabled = model.isNotBlank() && !applied
                setText(when {
                    applied -> R.string.tablet_connection_active
                    tabletPlan -> R.string.tablet_use_plan
                    else -> R.string.tablet_use_api
                })
            }
            views.findViewById<Button>(R.id.runtime_forget_key).isEnabled = Connections.custom(connection)
        }
        if (usePlan) renderPlan(views, state)
    }

    private fun renderPlan(views: View, state: ChatGptStatus) {
        val active = planAccount(state)
        val showError = lostPlan || (state.error.isNotEmpty() &&
            (tabletRoute == null || pendingPlan || active?.connected != true))
        val tabletPlan = tabletRoute == "plan"
        if (tabletPlan) {
            // Keep the current recovery controls at the top even after scrolling to an account.
            val recovering = state.busy || showError
            views.findViewById<View>(R.id.provider_intro).visibility = if (recovering) View.GONE else View.VISIBLE
            views.findViewById<View>(R.id.runtime_chatgpt_usage).visibility = if (state.busy) View.GONE else View.VISIBLE
            returnButton?.visibility = if (showError && !state.busy) View.VISIBLE else View.GONE
            if (recovering) views.scrollTo(0, 0)
        }
        // Only an unset or removed account follows the account file. A chosen plan account stays
        // chosen until select() publishes it, so the screen never reverts to the old active one.
        if (tabletRoute == null && !pendingPlan && active?.connected == true && state.accounts.none { it.id == connection }) {
            connection = active.id
            app.saveConnection(active.id)
        }
        views.findViewById<TextView>(R.id.runtime_chatgpt_status).apply {
            val expired = active?.expired == true
            text = when {
                tabletPlan && state.openingBrowser -> context.getString(R.string.tablet_browser_opening)
                tabletPlan && state.waitingForBrowser -> context.getString(R.string.tablet_browser_waiting)
                state.waitingForBrowser -> context.getString(R.string.chatgpt_browser_pending)
                state.busy -> context.getString(R.string.chatgpt_processing)
                lostPlan -> context.getString(R.string.tablet_browser_interrupted)
                showError -> context.runtimeError(state.error)
                expired && tabletRoute == "plan" && (active?.canRefresh != true || !active.plan) ->
                    context.getString(R.string.tablet_plan_authorize)
                expired -> context.getString(
                    if (active?.canRefresh == true && active.plan) R.string.chatgpt_expired
                    else R.string.chatgpt_error_expired
                )
                active?.connected == true && active.plan -> context.getString(R.string.chatgpt_connected, active.label)
                active?.connected == true -> context.getString(R.string.chatgpt_permission_missing, active.label)
                else -> context.getString(R.string.chatgpt_disconnected)
            }
            val warning = !state.busy && (expired || showError)
            setTextColor(context.getColor(if (warning) R.color.answer_incorrect else R.color.muted_foreground))
        }
        val account = views.findViewById<Button>(R.id.runtime_chatgpt_account)
        account.text = active?.label ?: account.context.getString(R.string.chatgpt_accounts)
        account.visibility = if (state.accounts.isNotEmpty() && !(tabletPlan && state.busy)) View.VISIBLE else View.GONE
        account.isEnabled = !state.busy
        views.findViewById<Button>(R.id.runtime_chatgpt_add).visibility = account.visibility
        views.findViewById<Button>(R.id.runtime_chatgpt_add).isEnabled = !state.busy
        views.findViewById<View>(R.id.runtime_chatgpt_retry).visibility =
            if (state.waitingForBrowser) View.VISIBLE else View.GONE
        views.findViewById<Button>(R.id.runtime_chatgpt_sign_in).setText(when {
            state.busy -> R.string.chatgpt_cancel
            showError -> R.string.chatgpt_retry
            tabletRoute == "plan" && active?.connected == true -> R.string.tablet_plan_reconnect
            else -> R.string.chatgpt_continue
        })
        views.findViewById<Button>(R.id.chatgpt_sign_out).isEnabled =
            active?.connected == true && !state.busy
    }

    override fun onShown() {
        super.onShown()
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val views = pageView ?: return
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        if (tabletRoute == null) connection = initialConnection()
        if (tabletRoute == "api") {
            updateKeyStatus()
            return
        }
        scope?.launch {
            app.chatGpt.state.collect { state ->
                if (pendingPlan && !state.busy && state.error.isEmpty()) {
                    pendingPlan = false
                    if (Connections.isPlan(state.signedIn) && state.signedIn == state.active) {
                        if (tabletRoute == "plan") {
                            app.modelCatalog.forget(state.signedIn)
                            tablet()?.testedAt = 0L
                        }
                        chooseConnection(state.signedIn)
                    }
                }
                render(views)
                val welcomeAccount = if (tabletRoute == "plan") planAccount(state)?.id.orEmpty() else state.active
                if (!state.busy && dialog == null && Connections.isPlan(connection) && welcomeAccount.isNotEmpty()) {
                    try {
                        val tablet = tabletRoute == "plan"
                        if (app.chatGpt.needsWelcome(welcomeAccount) &&
                            (!tablet || (connection == welcomeAccount && dialog == null))) dialog =
                            AlertDialog.Builder(views.context)
                                .setTitle(if (tablet) R.string.chatgpt_use_plan else R.string.chatgpt_welcome_title)
                                .setMessage(if (tablet) R.string.tablet_plan_welcome else R.string.chatgpt_welcome)
                                .setPositiveButton(if (tablet) R.string.dialog_ok else R.string.chatgpt_got_it) { _, _ ->
                                    action { app.chatGpt.acknowledgeWelcome(welcomeAccount) }
                                }
                                .setOnDismissListener { dialog = null }.show()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        status(R.string.runtime_storage_error)
                    }
                }
            }
        }
        action {
            app.chatGpt.reload()
            render(views)
            if (tabletRoute == "plan") return@action
            updateKeyStatus()
            views.findViewById<TextView>(R.id.research_key_status)
                .setText(if (withContext(Dispatchers.IO) { app.searchCredentials.hasSavedKey() }) R.string.research_key_saved else R.string.research_key_absent)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("pendingPlan", pendingPlan)
        outState.putBoolean("lostPlan", lostPlan)
        if (tabletRoute == "plan") outState.putString("tabletAccount", connection)
        tabletModel?.let { (target, model) ->
            outState.putString("tabletTarget", target)
            outState.putString("tabletModel", model)
        }
    }

    override fun onHidden() {
        pageView?.findViewById<EditText>(R.id.runtime_key)?.text?.clear()
        pageView?.findViewById<EditText>(R.id.research_key)?.text?.clear()
        activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        (dialog as? ChoiceBottomSheet)?.dismissWithoutAnimation() ?: dialog?.dismiss()
        dialog = null
        scope?.cancel(); scope = null
        super.onHidden()
    }

    override fun onDestroyView() {
        scope?.cancel(); scope = null
        (dialog as? ChoiceBottomSheet)?.dismissWithoutAnimation() ?: dialog?.dismiss()
        dialog = null
        returnButton = null
        pageView = null
        super.onDestroyView()
    }
}
