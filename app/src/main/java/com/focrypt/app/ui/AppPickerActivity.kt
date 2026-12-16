package com.focrypt.app.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.focrypt.app.R
import com.focrypt.app.data.InstalledApp
import com.focrypt.app.data.InstalledAppsRepository
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class AppPickerActivity : AppCompatActivity() {

    private enum class AppFilter {
        ALL,
        USER,
        SYSTEM,
    }

    private lateinit var selectedCountText: TextView
    private lateinit var searchInput: EditText
    private lateinit var btnFilterAll: Button
    private lateinit var btnFilterUser: Button
    private lateinit var btnFilterSystem: Button
    private lateinit var appsRecyclerView: RecyclerView
    private lateinit var appsLoading: ProgressBar
    private lateinit var appsEmptyText: TextView
    private lateinit var adapter: AppPickerAdapter

    private val loadExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val selectedPackages = LinkedHashSet<String>()
    private val lockedSelectedPackages = LinkedHashSet<String>()
    private var allowedToSelectPackages: Set<String>? = null
    private var allApps: List<InstalledApp> = emptyList()
    private var currentQuery: String = ""
    private var currentFilter: AppFilter = AppFilter.ALL
    private var appsLoaded: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContentView(R.layout.activity_app_picker)
        InsetsHelper.applySystemBarPadding(findViewById(R.id.appPickerRoot))

        selectedCountText = findViewById(R.id.selectedCountText)
        searchInput = findViewById(R.id.searchInput)
        btnFilterAll = findViewById(R.id.btnFilterAll)
        btnFilterUser = findViewById(R.id.btnFilterUser)
        btnFilterSystem = findViewById(R.id.btnFilterSystem)
        appsRecyclerView = findViewById(R.id.appsRecyclerView)
        appsLoading = findViewById(R.id.appsLoading)
        appsEmptyText = findViewById(R.id.appsEmptyText)

        if (savedInstanceState != null) {
            selectedPackages.addAll(savedInstanceState.getStringArrayList(STATE_SELECTED).orEmpty())
            lockedSelectedPackages.addAll(
                savedInstanceState.getStringArrayList(STATE_LOCKED_SELECTED).orEmpty(),
            )
            allowedToSelectPackages = savedInstanceState
                .getStringArrayList(STATE_ALLOWED_TO_SELECT)
                ?.toSet()
            currentQuery = savedInstanceState.getString(STATE_QUERY, "")
            currentFilter = runCatching {
                AppFilter.valueOf(savedInstanceState.getString(STATE_FILTER, AppFilter.ALL.name))
            }.getOrDefault(AppFilter.ALL)
            searchInput.setText(currentQuery)
        } else {
            selectedPackages.addAll(
                intent.getStringArrayListExtra(EXTRA_INITIAL_SELECTED_PACKAGES).orEmpty(),
            )
            lockedSelectedPackages.addAll(
                intent.getStringArrayListExtra(EXTRA_LOCKED_SELECTED_PACKAGES).orEmpty(),
            )
            allowedToSelectPackages = intent
                .getStringArrayListExtra(EXTRA_ALLOWED_TO_SELECT_PACKAGES)
                ?.toSet()
        }

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener {
            finishWithSelection()
        }
        findViewById<Button>(R.id.btnDone).setOnClickListener {
            finishWithSelection()
        }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    finishWithSelection()
                }
            },
        )

        adapter = AppPickerAdapter { clickedApp ->
            val pkg = clickedApp.packageName
            if (pkg in selectedPackages) {
                if (pkg in lockedSelectedPackages) {
                    Toast.makeText(this, R.string.picker_locked_toast, Toast.LENGTH_SHORT).show()
                    return@AppPickerAdapter
                }
                selectedPackages.remove(pkg)
            } else {
                val allowed = allowedToSelectPackages
                if (allowed != null && pkg !in allowed) {
                    Toast.makeText(this, R.string.picker_locked_toast, Toast.LENGTH_SHORT).show()
                    return@AppPickerAdapter
                }
                selectedPackages.add(pkg)
            }
            applyFilterAndRender()
        }
        appsRecyclerView.layoutManager = LinearLayoutManager(this)
        appsRecyclerView.adapter = adapter

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                currentQuery = s?.toString().orEmpty()
                if (appsLoaded) {
                    applyFilterAndRender()
                }
            }
        })

        btnFilterAll.setOnClickListener { selectFilter(AppFilter.ALL) }
        btnFilterUser.setOnClickListener { selectFilter(AppFilter.USER) }
        btnFilterSystem.setOnClickListener { selectFilter(AppFilter.SYSTEM) }
        renderFilterButtons()

        updateSelectedCount()
        loadInstalledApps()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_QUERY, currentQuery)
        outState.putString(STATE_FILTER, currentFilter.name)
        outState.putStringArrayList(STATE_SELECTED, ArrayList(selectedPackages))
        outState.putStringArrayList(STATE_LOCKED_SELECTED, ArrayList(lockedSelectedPackages))
        allowedToSelectPackages?.let {
            outState.putStringArrayList(STATE_ALLOWED_TO_SELECT, ArrayList(it))
        }
    }

    override fun onDestroy() {
        loadExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun finishWithSelection() {
        val resultIntent = Intent().apply {
            putStringArrayListExtra(EXTRA_RESULT_SELECTED_PACKAGES, ArrayList(selectedPackages))
        }
        setResult(Activity.RESULT_OK, resultIntent)
        finish()
    }

    private fun loadInstalledApps() {
        appsLoading.visibility = View.VISIBLE
        appsEmptyText.visibility = View.GONE
        appsRecyclerView.visibility = View.GONE

        loadExecutor.execute {
            val loaded = InstalledAppsRepository.loadLaunchableApps(applicationContext)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                allApps = loaded
                appsLoaded = true
                appsLoading.visibility = View.GONE
                applyFilterAndRender()
            }
        }
    }

    private fun selectFilter(filter: AppFilter) {
        if (currentFilter == filter) return
        currentFilter = filter
        renderFilterButtons()
        if (appsLoaded) {
            applyFilterAndRender()
        }
    }

    private fun renderFilterButtons() {
        val options = listOf(
            AppFilter.ALL to btnFilterAll,
            AppFilter.USER to btnFilterUser,
            AppFilter.SYSTEM to btnFilterSystem,
        )
        for ((filter, button) in options) {
            val selected = currentFilter == filter
            button.setBackgroundResource(
                if (selected) R.drawable.bg_btn_primary else R.drawable.bg_btn_secondary,
            )
            button.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (selected) R.color.text_on_accent else R.color.text_primary,
                ),
            )
        }
    }

    private fun applyFilterAndRender() {
        updateSelectedCount()

        val byCategory = when (currentFilter) {
            AppFilter.ALL -> allApps
            AppFilter.USER -> allApps.filter { !it.isSystemApp }
            AppFilter.SYSTEM -> allApps.filter { it.isSystemApp }
        }
        val query = currentQuery.trim()
        val filtered = if (query.isEmpty()) {
            byCategory
        } else {
            byCategory.filter { app ->
                app.label.contains(query, ignoreCase = true) ||
                    app.packageName.contains(query, ignoreCase = true)
            }
        }

        val sorted = filtered.sortedWith(
            compareByDescending<InstalledApp> { it.packageName in selectedPackages }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.label },
        )

        adapter.submitList(
            apps = sorted,
            selected = selectedPackages.toSet(),
            lockedSelected = lockedSelectedPackages.toSet(),
            allowedToSelect = allowedToSelectPackages,
        )
        if (sorted.isEmpty()) {
            appsEmptyText.visibility = View.VISIBLE
            appsRecyclerView.visibility = View.GONE
        } else {
            appsEmptyText.visibility = View.GONE
            appsRecyclerView.visibility = View.VISIBLE
        }
    }

    private fun updateSelectedCount() {
        selectedCountText.text = "${selectedPackages.size} selected"
    }

    companion object {
        const val EXTRA_INITIAL_SELECTED_PACKAGES = "extra_initial_selected_packages"
        const val EXTRA_LOCKED_SELECTED_PACKAGES = "extra_locked_selected_packages"
        const val EXTRA_ALLOWED_TO_SELECT_PACKAGES = "extra_allowed_to_select_packages"
        const val EXTRA_RESULT_SELECTED_PACKAGES = "extra_result_selected_packages"

        private const val STATE_QUERY = "state_query"
        private const val STATE_FILTER = "state_filter"
        private const val STATE_SELECTED = "state_selected"
        private const val STATE_LOCKED_SELECTED = "state_locked_selected"
        private const val STATE_ALLOWED_TO_SELECT = "state_allowed_to_select"

        fun createIntent(
            context: Context,
            initialPackages: Collection<String>,
            lockedSelectedPackages: Collection<String> = emptySet(),
            allowedToSelectPackages: Collection<String>? = null,
        ): Intent {
            return Intent(context, AppPickerActivity::class.java).apply {
                putStringArrayListExtra(EXTRA_INITIAL_SELECTED_PACKAGES, ArrayList(initialPackages))
                if (lockedSelectedPackages.isNotEmpty()) {
                    putStringArrayListExtra(
                        EXTRA_LOCKED_SELECTED_PACKAGES,
                        ArrayList(lockedSelectedPackages),
                    )
                }
                if (allowedToSelectPackages != null) {
                    putStringArrayListExtra(
                        EXTRA_ALLOWED_TO_SELECT_PACKAGES,
                        ArrayList(allowedToSelectPackages),
                    )
                }
            }
        }
    }
}
