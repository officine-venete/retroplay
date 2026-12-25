package com.retroplay.player

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.EditorInfo
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.ImageButton
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : Activity(), PlayerService.Listener {

    private var svc: PlayerService? = null
    private val ui = Handler(Looper.getMainLooper())
    private var pendingUris: List<Uri>? = null

    private lateinit var status: TextView
    private lateinit var time: TextView
    private lateinit var title: TextView
    private lateinit var tech: TextView
    private lateinit var spectrum: SpectrumView
    private lateinit var seek: SeekBar
    private lateinit var volume: SeekBar
    private lateinit var btnShuffle: Button
    private lateinit var btnRepeat: Button
    private lateinit var btnEq: Button
    private lateinit var btnPl: Button
    private lateinit var btnPlay: ImageButton
    private lateinit var playLed: View
    private lateinit var miniBar: View
    private lateinit var miniTitle: TextView
    private lateinit var miniTime: TextView
    private lateinit var miniLed: View
    private lateinit var eqPanel: View
    private lateinit var eqOn: Button
    private lateinit var eqBands: LinearLayout
    private lateinit var plPanel: View
    private lateinit var radioPanel: View
    private lateinit var btnRadio: Button
    private lateinit var radioList: ListView
    private lateinit var radioStatus: TextView
    private lateinit var radioEmpty: TextView
    private lateinit var radioQuery: EditText
    private lateinit var radioUrl: EditText
    private val stations = ArrayList<Station>()
    private val stationAdapter = StationAdapter()
    private var radioLoaded = false
    private val favorites = ArrayList<Station>()
    /** Cosa mostra il pannello: "top", "fav", "tag:<genere>" o "name:<testo>". */
    private var radioMode = "top"
    private var radioCountry = ""
    private var radioOrder = "votes"
    private val genreKeys = HashMap<String, Button>()
    private lateinit var plInfo: TextView
    private lateinit var listView: ListView

    private val adapter = PlAdapter()
    private val eqBars = mutableListOf<SeekBar>()
    private var selected = -1
    private var showRemaining = false
    private var userSeeking = false
    private var lastTitle = ""

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val s = (binder as PlayerService.LocalBinder).service
            svc = s
            s.listeners.add(this@MainActivity)
            volume.progress = (s.volume * 100).toInt()
            buildEq()
            pendingUris?.let { s.addUris(it) }
            pendingUris = null
            startVisualizer()
            onPlayerChanged()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            svc = null
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            updateTime()
            ui.postDelayed(this, 250)
        }
    }

    // ------------------------------------------------------------------ ciclo di vita

    override fun onCreate(savedInstanceState: Bundle?) {
        // Interfaccia scelta: va applicata prima di creare la schermata
        val skin = getSharedPreferences("ui", Context.MODE_PRIVATE).getString("skin", "alluminio")
        setTheme(when (skin) {
            "grigio" -> R.style.Theme_RetroPlay_Grigio
            "chiaro" -> R.style.Theme_RetroPlay_Chiaro
            else -> R.style.Theme_RetroPlay
        })
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        status = findViewById(R.id.status)
        time = findViewById(R.id.time)
        title = findViewById(R.id.title)
        tech = findViewById(R.id.tech)
        spectrum = findViewById(R.id.spectrum)
        seek = findViewById(R.id.seek)
        volume = findViewById(R.id.volume)
        btnShuffle = findViewById(R.id.btnShuffle)
        btnRepeat = findViewById(R.id.btnRepeat)
        btnEq = findViewById(R.id.btnEq)
        btnPl = findViewById(R.id.btnPl)
        btnPlay = findViewById(R.id.btnPlay)
        playLed = findViewById(R.id.playLed)
        miniBar = findViewById(R.id.miniBar)
        miniTitle = findViewById(R.id.miniTitle)
        miniTime = findViewById(R.id.miniTime)
        miniLed = findViewById(R.id.miniLed)
        miniTitle.isSelected = true
        eqPanel = findViewById(R.id.eqPanel)
        eqOn = findViewById(R.id.eqOn)
        eqBands = findViewById(R.id.eqBands)
        plPanel = findViewById(R.id.plPanel)
        radioPanel = findViewById(R.id.radioPanel)
        btnRadio = findViewById(R.id.btnRadio)
        radioList = findViewById(R.id.radioList)
        radioStatus = findViewById(R.id.radioStatus)
        radioEmpty = findViewById(R.id.radioEmpty)
        radioQuery = findViewById(R.id.radioQuery)
        radioUrl = findViewById(R.id.radioUrl)
        radioList.adapter = stationAdapter
        radioList.emptyView = radioEmpty
        plInfo = findViewById(R.id.plInfo)
        listView = findViewById(R.id.playlist)

        title.isSelected = true // avvia lo scorrimento del titolo
        spectrum.visStyle = getSharedPreferences("ui", Context.MODE_PRIVATE).getInt("vis_style", 0)
        listView.adapter = adapter
        listView.emptyView = findViewById(R.id.plEmpty)

        val prefs = getSharedPreferences("ui", Context.MODE_PRIVATE)
        setPanel(eqPanel, btnEq, prefs.getBoolean("eq_visible", false))
        setPanel(plPanel, btnPl, prefs.getBoolean("pl_visible", true))
        setPanel(radioPanel, btnRadio, prefs.getBoolean("radio_visible", false))
        radioCountry = prefs.getString("radio_country", "") ?: ""
        radioOrder = prefs.getString("radio_order", "votes") ?: "votes"
        radioMode = prefs.getString("radio_mode", "top") ?: "top"
        if (radioMode.startsWith("name:")) radioMode = "top"
        favorites.addAll(FavoriteStore.load(this))
        buildRadioFilters()
        if (radioPanel.visibility == View.VISIBLE) loadStations()

        bindControls()
        bindMiniBar()
        bindSkins(skin ?: "alluminio")
        handleIntent(intent)

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }

        val i = Intent(this, PlayerService::class.java)
        startService(i)
        bindService(i, conn, Context.BIND_AUTO_CREATE)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        ui.post(ticker)
        startVisualizer()
    }

    override fun onStop() {
        ui.removeCallbacks(ticker)
        stopVisualizer()
        super.onStop()
    }

    override fun onDestroy() {
        svc?.listeners?.remove(this)
        try { unbindService(conn) } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun handleIntent(i: Intent?) {
        if (i?.action == Intent.ACTION_VIEW) {
            i.data?.let { uri ->
                val s = svc
                if (s != null) s.addUris(listOf(uri)) else pendingUris = listOf(uri)
            }
        }
    }

    // ------------------------------------------------------------------ controlli

    private fun bindControls() {
        findViewById<View>(R.id.btnPrev).setOnClickListener { svc?.previous() }
        btnPlay.setOnClickListener {
            val s = svc ?: return@setOnClickListener
            if (s.playlist.isEmpty()) openFiles() else s.play()
        }
        findViewById<View>(R.id.btnPause).setOnClickListener { svc?.togglePause() }
        findViewById<View>(R.id.btnStop).setOnClickListener { svc?.stop() }
        findViewById<View>(R.id.btnNext).setOnClickListener { svc?.next() }
        findViewById<View>(R.id.btnOpen).setOnClickListener { openFiles() }
        findViewById<View>(R.id.btnDonate).setOnClickListener {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(DONATE_URL)))
            } catch (_: Exception) {
                toast("Nessun browser trovato")
            }
        }

        btnShuffle.setOnClickListener { svc?.let { it.shuffle = !it.shuffle; onPlayerChanged() } }
        btnRepeat.setOnClickListener { svc?.let { it.repeat = (it.repeat + 1) % 3; onPlayerChanged() } }

        btnEq.setOnClickListener { togglePanel(eqPanel, btnEq, "eq_visible") }
        btnPl.setOnClickListener { togglePanel(plPanel, btnPl, "pl_visible") }
        btnRadio.setOnClickListener { showRadio(radioPanel.visibility != View.VISIBLE) }
        findViewById<View>(R.id.radioClose).setOnClickListener { showRadio(false) }
        findViewById<View>(R.id.radioSearch).setOnClickListener { searchName() }
        radioQuery.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEARCH) { searchName(); true } else false
        }
        findViewById<View>(R.id.radioAddUrl).setOnClickListener { addRadioLink() }
        radioUrl.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_DONE) { addRadioLink(); true } else false
        }
        radioList.setOnItemClickListener { _, _, pos, _ ->
            val st = stations.getOrNull(pos) ?: return@setOnItemClickListener
            playRadio(st.name, st.url, st.kbps)
        }

        findViewById<View>(R.id.clock).setOnClickListener {
            showRemaining = !showRemaining
            updateTime()
        }
        spectrum.setOnClickListener {
            if (!spectrum.available) askAudioPermission()
            else {
                spectrum.nextStyle()
                getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putInt("vis_style", spectrum.visStyle).apply()
            }
        }

        volume.setOnSeekBarChangeListener(object : SimpleSeek() {
            override fun onProgressChanged(b: SeekBar, p: Int, fromUser: Boolean) {
                if (fromUser) svc?.volume = p / 100f
            }
        })
        seek.setOnSeekBarChangeListener(object : SimpleSeek() {
            override fun onStartTrackingTouch(b: SeekBar) { userSeeking = true }
            override fun onStopTrackingTouch(b: SeekBar) {
                userSeeking = false
                val s = svc ?: return
                if (s.duration > 0) s.seekTo(b.progress * s.duration / 1000)
            }
        })

        // Playlist: tocco = riproduci, tocco lungo = seleziona (per spostare/rimuovere)
        listView.setOnItemClickListener { _, _, pos, _ ->
            selected = pos
            svc?.playIndex(pos)
        }
        listView.setOnItemLongClickListener { _, _, pos, _ ->
            selected = if (selected == pos) -1 else pos
            adapter.notifyDataSetChanged()
            true
        }
        findViewById<View>(R.id.plAdd).setOnClickListener { openFiles() }
        findViewById<View>(R.id.plDir).setOnClickListener { openFolder() }
        findViewById<View>(R.id.plRem).setOnClickListener {
            val s = svc ?: return@setOnClickListener
            if (selected < 0) { toast("Tieni premuto un brano per selezionarlo"); return@setOnClickListener }
            s.remove(selected)
            if (selected >= s.playlist.size) selected = s.playlist.size - 1
            adapter.notifyDataSetChanged()
        }
        findViewById<View>(R.id.plUp).setOnClickListener { moveSelected(-1) }
        findViewById<View>(R.id.plDown).setOnClickListener { moveSelected(1) }
        findViewById<View>(R.id.plClear).setOnClickListener {
            svc?.clear(); selected = -1
        }

        // Equalizzatore
        eqOn.setOnClickListener { svc?.let { it.setEqEnabled(!it.eqEnabled); refreshEq() } }
        findViewById<View>(R.id.eqReset).setOnClickListener { svc?.resetEq(); refreshEq() }
        findViewById<View>(R.id.eqBass).setOnClickListener { preset(intArrayOf(8, 5, 0, -1, -2)) }
        findViewById<View>(R.id.eqVoice).setOnClickListener { preset(intArrayOf(-3, -1, 4, 3, 0)) }
        findViewById<View>(R.id.eqTreble).setOnClickListener { preset(intArrayOf(-2, -1, 0, 4, 7)) }
    }

    /** Menu a tendina in alto a destra per scegliere l'interfaccia. */
    private fun bindSkins(current: String) {
        val names = listOf("alluminio" to "Alluminio", "grigio" to "Grigio", "chiaro" to "Chiaro")
        val anchor = findViewById<TextView>(R.id.skinMenu)
        anchor.text = "${current.uppercase()} ▾"
        anchor.setOnClickListener {
            val menu = PopupMenu(ContextThemeWrapper(this, R.style.SkinPopup), anchor, Gravity.END)
            names.forEachIndexed { i, (_, label) -> menu.menu.add(0, i, i, label) }
            menu.menu.setGroupCheckable(0, true, true)
            menu.menu.getItem(names.indexOfFirst { it.first == current }.coerceAtLeast(0)).isChecked = true
            menu.setOnMenuItemClickListener { item ->
                val chosen = names[item.itemId].first
                if (chosen != current) {
                    getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putString("skin", chosen).apply()
                    recreate()
                }
                true
            }
            menu.show()
        }
    }

    /** Barra compatta: compare quando i tasti principali escono in alto scorrendo. */
    private fun bindMiniBar() {
        findViewById<View>(R.id.miniPrev).setOnClickListener { svc?.previous() }
        findViewById<View>(R.id.miniPlay).setOnClickListener {
            val s = svc ?: return@setOnClickListener
            if (s.playlist.isEmpty()) openFiles() else s.play()
        }
        findViewById<View>(R.id.miniPause).setOnClickListener { svc?.togglePause() }
        findViewById<View>(R.id.miniStop).setOnClickListener { svc?.stop() }
        findViewById<View>(R.id.miniNext).setOnClickListener { svc?.next() }

        val scroll = findViewById<androidx.core.widget.NestedScrollView>(R.id.scroll)
        val content = findViewById<View>(R.id.content)
        val controls = findViewById<View>(R.id.mainControls)
        scroll.setOnScrollChangeListener(androidx.core.widget.NestedScrollView.OnScrollChangeListener { _, _, y, _, _ ->
            var top = 0
            var v: View = controls
            while (v !== content) {
                top += v.top
                v = v.parent as? View ?: break
            }
            // appena i tasti principali iniziano a uscire dallo schermo in alto
            showMiniBar(y > top + controls.height / 4)
        })
    }

    private fun showMiniBar(show: Boolean) {
        val visible = miniBar.visibility == View.VISIBLE
        if (show == visible) return
        miniBar.animate().cancel()
        if (show) {
            miniBar.alpha = 0f
            miniTime.text = time.text
            miniBar.visibility = View.VISIBLE
            miniBar.animate().alpha(1f).setDuration(150).start()
        } else {
            miniBar.animate().alpha(0f).setDuration(120).withEndAction { miniBar.visibility = View.GONE }.start()
        }
    }

    // ------------------------------------------------------------------ web radio

    private fun showRadio(show: Boolean) {
        setPanel(radioPanel, btnRadio, show)
        getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putBoolean("radio_visible", show).apply()
        if (!show) { hideKeyboard(); return }
        if (!radioLoaded) loadStations()
        // porta il pannello in vista
        val scroll = findViewById<androidx.core.widget.NestedScrollView>(R.id.scroll)
        scroll.post { scroll.smoothScrollTo(0, (radioPanel.top - (130 * resources.displayMetrics.density).toInt()).coerceAtLeast(0)) }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(radioQuery.windowToken, 0)
        radioQuery.clearFocus(); radioUrl.clearFocus()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** Crea i tasti dei generi e collega i menu Paese e Ordine. */
    private fun buildRadioFilters() {
        val row = findViewById<LinearLayout>(R.id.radioGenres)
        val keys = listOf("fav" to "★ PREFERITE", "top" to "TOP") +
            RadioApi.GENRES.map { (label, tag) -> "tag:$tag" to label.uppercase() }
        keys.forEach { (mode, label) ->
            val b = Button(this, null, 0, R.style.PlKey)
            b.text = label
            b.setPadding(dp(12), dp(1), dp(12), dp(5))
            b.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)).apply { marginEnd = dp(4) }
            b.compoundDrawablePadding = dp(6)
            b.setOnClickListener { setRadioMode(mode) }
            row.addView(b)
            genreKeys[mode] = b
        }
        markRadioMode()

        val country = findViewById<Button>(R.id.radioCountry)
        val order = findViewById<Button>(R.id.radioOrder)
        fun labels() {
            val c = RadioApi.COUNTRIES.firstOrNull { it.second == radioCountry }?.first ?: radioCountry
            country.text = "PAESE: ${c.uppercase()} ▾"
            order.text = "${(RadioApi.ORDERS.firstOrNull { it.second == radioOrder }?.first ?: "Più votate").uppercase()} ▾"
        }
        labels()
        country.setOnClickListener {
            pickFrom(country, RadioApi.COUNTRIES, radioCountry) {
                radioCountry = it; labels(); saveRadioPrefs(); loadStations()
            }
        }
        order.setOnClickListener {
            pickFrom(order, RadioApi.ORDERS, radioOrder) {
                radioOrder = it; labels(); saveRadioPrefs(); loadStations()
            }
        }
    }

    private fun pickFrom(anchor: View, items: List<Pair<String, String>>, current: String, onPick: (String) -> Unit) {
        val menu = PopupMenu(ContextThemeWrapper(this, R.style.SkinPopup), anchor, Gravity.START)
        items.forEachIndexed { i, (label, _) -> menu.menu.add(0, i, i, label) }
        menu.menu.setGroupCheckable(0, true, true)
        items.indexOfFirst { it.second == current }.takeIf { it >= 0 }?.let { menu.menu.getItem(it).isChecked = true }
        menu.setOnMenuItemClickListener { onPick(items[it.itemId].second); true }
        menu.show()
    }

    private fun saveRadioPrefs() {
        getSharedPreferences("ui", Context.MODE_PRIVATE).edit()
            .putString("radio_country", radioCountry).putString("radio_order", radioOrder)
            .putString("radio_mode", radioMode).apply()
    }

    private fun setRadioMode(mode: String) {
        radioMode = mode
        markRadioMode()
        saveRadioPrefs()
        loadStations()
    }

    /** Accende la spia sul tasto del genere scelto. */
    private fun markRadioMode() {
        genreKeys.forEach { (mode, b) ->
            val on = mode == radioMode
            b.setCompoundDrawablesWithIntrinsicBounds(if (on) getDrawable(R.drawable.led_on) else null, null, null, null)
        }
    }

    private fun searchName() {
        val q = radioQuery.text.toString().trim()
        radioMode = if (q.isEmpty()) "top" else "name:$q"
        markRadioMode()
        loadStations()
    }

    private fun countryLabel(): String =
        if (radioCountry.isEmpty()) "nel mondo"
        else "in " + (RadioApi.COUNTRIES.firstOrNull { it.second == radioCountry }?.first ?: radioCountry)

    /** Carica le stazioni secondo genere/ricerca, paese e ordine scelti. */
    private fun loadStations() {
        hideKeyboard()
        radioLoaded = true
        stations.clear(); stationAdapter.notifyDataSetChanged()
        val mode = radioMode
        if (mode == "fav") {
            stations.addAll(favorites); stationAdapter.notifyDataSetChanged()
            radioStatus.text = "Le tue preferite · ${favorites.size}"
            radioEmpty.text = "Nessuna preferita.\nTocca ☆ accanto a una stazione per salvarla qui."
            return
        }
        radioStatus.text = "Cerco…"
        radioEmpty.text = "Cerco le stazioni…"
        val orderLabel = (RadioApi.ORDERS.firstOrNull { it.second == radioOrder }?.first ?: "").lowercase()
        Thread {
            val result = try {
                Result.success(when {
                    mode.startsWith("tag:") -> RadioApi.search(tag = mode.substring(4), country = radioCountry, order = radioOrder)
                    mode.startsWith("name:") -> RadioApi.search(name = mode.substring(5), country = radioCountry, order = radioOrder)
                    else -> RadioApi.search(country = radioCountry, order = radioOrder)
                })
            } catch (e: Exception) { Result.failure(e) }
            ui.post {
                if (isFinishing || isDestroyed || mode != radioMode) return@post
                result.onSuccess { list ->
                    stations.clear(); stations.addAll(list)
                    stationAdapter.notifyDataSetChanged()
                    radioList.setSelection(0)
                    val what = when {
                        mode.startsWith("tag:") -> RadioApi.GENRES.firstOrNull { it.second == mode.substring(4) }?.first ?: mode.substring(4)
                        mode.startsWith("name:") -> "\"${mode.substring(5)}\""
                        else -> "Top"
                    }
                    radioStatus.text = if (list.isEmpty()) "Nessuna stazione trovata"
                        else "$what ${countryLabel()} · $orderLabel · ${list.size}"
                    radioEmpty.text = "Nessuna stazione trovata.\nProva un altro genere o scegli Paese: Mondo."
                }.onFailure {
                    radioStatus.text = "Catalogo non raggiungibile"
                    radioEmpty.text = "Controlla la connessione a internet e riprova."
                    radioLoaded = false
                }
            }
        }.start()
    }

    private fun isFavorite(st: Station) = favorites.any { it.url == st.url }

    private fun toggleFavorite(st: Station) {
        if (isFavorite(st)) {
            favorites.removeAll { it.url == st.url }
            toast("Tolta dalle preferite")
        } else {
            favorites.add(0, st)
            toast("★ ${st.name} aggiunta alle preferite")
        }
        FavoriteStore.save(this, favorites)
        if (radioMode == "fav") loadStations() else stationAdapter.notifyDataSetChanged()
    }

    private fun addRadioLink() {
        val link = radioUrl.text.toString().trim()
        if (!link.startsWith("http://", true) && !link.startsWith("https://", true)) {
            toast("Il link deve iniziare con http:// o https://")
            return
        }
        val name = Uri.parse(link).host?.removePrefix("www.") ?: "Radio"
        playRadio(name, link, -1)
        radioUrl.setText("")
    }

    /** Risolve eventuali playlist .m3u/.pls, poi aggiunge la radio e la fa partire. */
    private fun playRadio(name: String, link: String, kbps: Int) {
        hideKeyboard()
        toast("Mi collego a $name…")
        Thread {
            val url = try { Result.success(RadioApi.resolve(link)) } catch (e: Exception) { Result.failure(e) }
            ui.post {
                url.onSuccess { svc?.addStream(name, it, kbps) }
                    .onFailure { toast("Link non valido o radio non raggiungibile") }
            }
        }.start()
    }

    inner class StationAdapter : BaseAdapter() {
        override fun getCount() = stations.size
        override fun getItem(position: Int): Any = stations[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = convertView ?: layoutInflater.inflate(R.layout.item_station, parent, false)
            val st = stations[position]
            v.findViewById<TextView>(R.id.stName).text = st.name
            v.findViewById<TextView>(R.id.stInfo).text = listOf(
                st.country, st.codec.lowercase(), if (st.kbps > 0) "${st.kbps} kbps" else "", st.tags
            ).filter { it.isNotBlank() }.joinToString(" · ")
            val fav = v.findViewById<TextView>(R.id.stFav)
            val on = isFavorite(st)
            fav.text = if (on) "★" else "☆"
            fav.setTextColor(getColor(if (on) R.color.lcd_text else R.color.lcd_dim))
            fav.setOnClickListener { toggleFavorite(st) }
            return v
        }
    }

    private fun moveSelected(dir: Int) {
        val s = svc ?: return
        if (selected < 0) { toast("Tieni premuto un brano per selezionarlo"); return }
        selected = s.move(selected, dir)
        listView.smoothScrollToPosition(selected)
    }

    private fun openFiles() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_OPEN)
        } catch (_: Exception) {
            toast("Nessuna app per scegliere i file")
        }
    }

    private fun openFolder() {
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_TREE)
        } catch (_: Exception) {
            toast("Nessuna app per scegliere le cartelle")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        if (requestCode == REQ_TREE) {
            val tree = data.data ?: return
            try {
                contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
            val s = svc ?: return
            toast("Cerco i brani nella cartella…")
            s.addTree(tree) { n ->
                toast(if (n > 0) "+$n brani aggiunti" else "Nessun file audio trovato")
            }
            return
        }
        if (requestCode != REQ_OPEN) return
        val uris = mutableListOf<Uri>()
        data.clipData?.let { c -> for (k in 0 until c.itemCount) uris.add(c.getItemAt(k).uri) }
        if (uris.isEmpty()) data.data?.let { uris.add(it) }
        for (u in uris) {
            try {
                contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
        }
        val s = svc
        if (s != null) s.addUris(uris) else pendingUris = uris
    }

    private fun setPanel(panel: View, btn: Button, visible: Boolean) {
        panel.visibility = if (visible) View.VISIBLE else View.GONE
        setToggle(btn, visible)
    }

    private fun togglePanel(panel: View, btn: Button, key: String) {
        val show = panel.visibility != View.VISIBLE
        setPanel(panel, btn, show)
        getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putBoolean(key, show).apply()
    }

    /** Accende o spegne la spia LED sopra la scritta del tasto. */
    private fun setToggle(btn: Button, on: Boolean) {
        btn.setCompoundDrawablesWithIntrinsicBounds(null, getDrawable(if (on) R.drawable.led_on else R.drawable.led_off), null, null)
    }

    // ------------------------------------------------------------------ equalizzatore

    private fun buildEq() {
        val s = svc ?: return
        eqBands.removeAllViews()
        eqBars.clear()
        if (!s.hasEq) {
            eqBands.addView(TextView(this).apply {
                text = "Equalizzatore non disponibile su questo telefono"
                setTextColor(getColor(R.color.ink))
            })
            return
        }
        val r = s.eqRange
        for (i in 0 until s.eqBandCount) {
            val row = layoutInflater.inflate(R.layout.item_band, eqBands, false)
            val hz = s.eqFreqHz(i)
            row.findViewById<TextView>(R.id.hz).text = if (hz >= 1000) "${hz / 1000}K" else "$hz"
            val db = row.findViewById<TextView>(R.id.db)
            val bar = row.findViewById<SeekBar>(R.id.bar)
            bar.max = r[1] / 100
            bar.min = r[0] / 100
            bar.progress = s.eqLevel(i) / 100
            db.text = dbLabel(bar.progress)
            bar.setOnSeekBarChangeListener(object : SimpleSeek() {
                override fun onProgressChanged(b: SeekBar, p: Int, fromUser: Boolean) {
                    db.text = dbLabel(p)
                    if (fromUser) {
                        if (!s.eqEnabled) s.setEqEnabled(true)
                        s.setEqLevel(i, p * 100)
                        refreshEqButton()
                    }
                }

                override fun onStopTrackingTouch(b: SeekBar) = s.saveEq()
            })
            eqBars.add(bar)
            eqBands.addView(row)
        }
        refreshEq()
    }

    private fun preset(db: IntArray) {
        svc?.applyPreset(db)
        refreshEq()
    }

    private fun refreshEq() {
        val s = svc ?: return
        eqBars.forEachIndexed { i, b -> b.progress = s.eqLevel(i) / 100 }
        refreshEqButton()
    }

    private fun refreshEqButton() {
        val on = svc?.eqEnabled == true
        setToggle(eqOn, on)
        eqBands.alpha = if (on) 1f else 0.45f
    }

    private fun dbLabel(v: Int) = if (v > 0) "+$v" else "$v"

    // ------------------------------------------------------------------ visualizzatore

    private fun askAudioPermission() {
        toast("Per le barre dello spettro Android chiede il permesso audio. Non registra nulla.")
        ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), REQ_AUDIO)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_AUDIO) startVisualizer()
    }

    /** Riceve i dati dello spettro dal servizio (che possiede l'unico Visualizer). */
    private val visSink = object : PlayerService.VisSink {
        override fun onFft(fft: ByteArray) = spectrum.setFft(fft)
        override fun onWave(wave: ByteArray) = spectrum.setWave(wave)
    }

    private fun startVisualizer() {
        val s = svc ?: return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            spectrum.available = false
            return
        }
        spectrum.available = s.attachVisualizer(visSink)
    }

    private fun stopVisualizer() {
        svc?.detachVisualizer(visSink)
    }

    // ------------------------------------------------------------------ aggiornamento schermata

    override fun onPlayerChanged() {
        val s = svc ?: return
        status.text = when (s.state) {
            PlayerService.State.PLAYING -> "► PLAY"
            PlayerService.State.PAUSED -> "II PAUSA"
            PlayerService.State.STOPPED -> "■ STOP"
        }
        status.setTextColor(getColor(if (s.state == PlayerService.State.STOPPED) R.color.lcd_dim else R.color.lcd_text))
        val led = if (s.state == PlayerService.State.PLAYING) R.drawable.led_green else R.drawable.led_off
        playLed.setBackgroundResource(led)
        miniLed.setBackgroundResource(led)
        if (s.state != PlayerService.State.PLAYING) spectrum.silence()

        val t = s.playlist.getOrNull(s.current)
        val newTitle = if (t != null && t.isStream) "*** ${s.current + 1}. ${t.name} (RADIO IN DIRETTA) ***"
        else if (t != null) "*** ${s.current + 1}. ${t.name} (${formatTime(t.durationMs)}) ***"
        else "*** RetroPlay — aggiungi dei brani ***"
        if (newTitle != lastTitle) {
            title.text = newTitle
            miniTitle.text = if (t != null) "${s.current + 1}. ${t.name}" else "RetroPlay"
            lastTitle = newTitle
        }
        tech.text = if (t != null && t.isStream)
            "RADIO · " + (if (t.kbps > 0) "${t.kbps} kbps" else "LIVE")
        else if (t != null && t.size > 0 && t.durationMs > 0)
            "${t.size * 8 / t.durationMs} kbps" else "--- kbps"

        setToggle(btnShuffle, s.shuffle)
        setToggle(btnRepeat, s.repeat > 0)
        btnRepeat.text = if (s.repeat == 2) "REP 1" else "REP"

        val total = s.playlist.sumOf { if (it.durationMs > 0) it.durationMs else 0L }
        plInfo.text = "${s.playlist.size} / ${formatTime(total)}"
        adapter.notifyDataSetChanged()
        updateTime()
    }

    private fun updateTime() {
        val s = svc ?: return
        val pos = s.position
        val dur = s.duration
        time.text = if (showRemaining && dur > 0) {
            "-" + formatTime(dur - pos)
        } else {
            val sec = pos / 1000
            "%02d:%02d".format(sec / 60, sec % 60)
        }
        if (miniBar.visibility == View.VISIBLE && miniTime.text.toString() != time.text.toString()) miniTime.text = time.text
        if (!userSeeking) seek.progress = if (dur > 0) (pos * 1000 / dur).toInt() else 0
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // ------------------------------------------------------------------ adapter playlist

    inner class PlAdapter : BaseAdapter() {
        override fun getCount() = svc?.playlist?.size ?: 0
        override fun getItem(position: Int): Any? = svc?.playlist?.getOrNull(position)
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = convertView ?: layoutInflater.inflate(R.layout.item_track, parent, false)
            val s = svc ?: return v
            val t = s.playlist.getOrNull(position) ?: return v
            val isCur = position == s.current
            val main = if (isCur) Color.WHITE else getColor(R.color.lcd_text)
            val dim = if (isCur) Color.WHITE else getColor(R.color.lcd_dim)
            v.findViewById<TextView>(R.id.num).apply { text = "${position + 1}."; setTextColor(dim) }
            v.findViewById<TextView>(R.id.name).apply { text = t.name; setTextColor(main) }
            v.findViewById<TextView>(R.id.dur).apply {
                text = if (t.isStream) "LIVE" else if (t.durationMs > 0) formatTime(t.durationMs) else ""
                setTextColor(dim)
            }
            v.setBackgroundColor(if (position == selected) getColor(R.color.sel) else Color.TRANSPARENT)
            return v
        }
    }

    abstract class SimpleSeek : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(b: SeekBar, p: Int, fromUser: Boolean) {}
        override fun onStartTrackingTouch(b: SeekBar) {}
        override fun onStopTrackingTouch(b: SeekBar) {}
    }

    companion object {
        private const val DONATE_URL = "https://www.paypal.com/paypalme/ManuelScapin"
        private const val REQ_OPEN = 1
        private const val REQ_NOTIF = 2
        private const val REQ_AUDIO = 3
        private const val REQ_TREE = 4
    }
}
