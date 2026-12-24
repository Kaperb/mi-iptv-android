package com.miiptv.tv

import android.app.Dialog
import android.content.ActivityNotFoundException
import android.widget.ScrollView
import org.json.JSONObject
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.view.MotionEvent
import android.widget.HorizontalScrollView
import android.widget.Toast
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.graphics.drawable.GradientDrawable
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.ImageView
import android.widget.ProgressBar
import androidx.media3.common.C
import com.bumptech.glide.Glide
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val BG = Color.parseColor("#0d1117")
private val FIELD = Color.parseColor("#1a222c")
private val FIELD_FOCUS = Color.parseColor("#244a46")
private val LINE = Color.parseColor("#252f3a")
private val HOVER = Color.parseColor("#1f2833")
private val TEXT = Color.parseColor("#e6edf3")
private val MUTED = Color.parseColor("#8b98a5")
private val ACCENT = Color.parseColor("#3ec1b0")
private val ACCENT_H = Color.parseColor("#7ae3d5")
private val ON_ACCENT = Color.parseColor("#06201c")
private const val MAX_ROWS = 3000
private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

class MainActivity : AppCompatActivity() {

    private enum class State { LOGIN, BROWSE, EPISODES, PLAYER }
    private enum class Mode(val label: String) { LIVE("TV"), MOVIE("Películas"), SERIES("Series"), RECENT("Continuar") }

    private val phone by lazy { resources.configuration.smallestScreenWidthDp < 600 }
    private lateinit var extLauncher: ActivityResultLauncher<Intent>
    private var extKey: String? = null
    private var extPkg = ""
    private var pendingMeta: JSONObject? = null
    private var curMeta: JSONObject? = null
    private var extMeta: JSONObject? = null
    private var seriesImg = ""
    private var detail: Dialog? = null

    private val ui = Handler(Looper.getMainLooper())
    private val hideInfo = Runnable { infoText.visibility = View.GONE }

    private lateinit var root: FrameLayout
    private lateinit var loginView: LinearLayout
    private lateinit var etServer: EditText
    private lateinit var etUser: EditText
    private lateinit var etPass: EditText
    private lateinit var btnLogin: Button
    private lateinit var loginMsg: TextView

    private lateinit var browseView: LinearLayout
    private lateinit var filterBar: LinearLayout
    private lateinit var btnCat: Button
    private lateinit var etSearch: EditText
    private lateinit var status: TextView
    private lateinit var list: ListView
    private val tabBtns = LinkedHashMap<Mode, Button>()
    private val rowAdapter = RowAdapter()
    private lateinit var grid: GridView
    private val gridAdapter = GridAdapter()
    private val store by lazy { getSharedPreferences("iptv", MODE_PRIVATE) }
    private var currentKey: String? = null
    private var curUrl = ""
    private var altTried = false
    private val saveTick = object : Runnable {
        override fun run() {
            if (state == State.PLAYER && !playingLive) saveProgress()
            ui.postDelayed(this, 10000)
        }
    }

    private lateinit var playerLayer: FrameLayout
    private lateinit var playerView: PlayerView
    private lateinit var infoText: TextView
    private lateinit var exo: ExoPlayer

    private var state = State.LOGIN
    private var mode = Mode.LIVE
    private var cfg: Cfg? = null
    private val cache = HashMap<Mode, List<Item>>()
    private var items: List<Item> = emptyList()
    private var visible: List<Item> = emptyList()
    private var category: String? = null
    private var episodes: List<Episode> = emptyList()
    private var episodesOpen = false
    private var seriesName = ""
    private var savedPos = 0
    private var liveList: List<Item> = emptyList()
    private var liveIndex = 0
    private var playingLive = false
    private var infoBase = ""
    private var infoExtra = ""
    private var epgToken = 0

    // ------------------------------------------------------------ ciclo de vida
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        extLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { onExtResult(it) }
        root = FrameLayout(this)
        root.setBackgroundColor(BG)
        setContentView(root)
        buildLogin()
        buildBrowse()
        buildPlayer()
        root.addView(loginView, ViewGroup.LayoutParams(MATCH, MATCH))
        root.addView(browseView, ViewGroup.LayoutParams(MATCH, MATCH))
        root.addView(playerLayer, ViewGroup.LayoutParams(MATCH, MATCH))

        val prefs = getSharedPreferences("iptv", MODE_PRIVATE)
        etServer.setText(prefs.getString("server", ""))
        etUser.setText(prefs.getString("user", ""))
        etPass.setText(prefs.getString("pass", ""))
        show(State.LOGIN)
        if (etServer.text.isNotEmpty() && etUser.text.isNotEmpty() && etPass.text.isNotEmpty()) doLogin()
    }

    override fun onStop() {
        super.onStop()
        saveProgress()
        exo.pause()
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        exo.release()
        super.onDestroy()
    }

    // ------------------------------------------------------------ utilidades de interfaz
    private fun dp(n: Int): Int = (n * resources.displayMetrics.density).toInt()

    private fun focusBg(normal: Int, focused: Int): StateListDrawable {
        val d = StateListDrawable()
        d.addState(intArrayOf(android.R.attr.state_focused), ColorDrawable(focused))
        d.addState(intArrayOf(), ColorDrawable(normal))
        return d
    }

    private fun styleBtn(b: Button, selected: Boolean) {
        b.background = focusBg(if (selected) ACCENT else HOVER, ACCENT_H)
        b.setTextColor(
            ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
                intArrayOf(ON_ACCENT, if (selected) ON_ACCENT else TEXT)
            )
        )
    }

    private fun newButton(label: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = label
        b.setAllCaps(false)
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (phone) 14f else 18f)
        if (phone) b.setPadding(dp(10), dp(4), dp(10), dp(4)) else b.setPadding(dp(18), dp(8), dp(18), dp(8))
        if (phone) b.minimumWidth = 0
        b.setOnClickListener { onClick() }
        styleBtn(b, false)
        return b
    }

    private fun newEdit(hintText: String, type: Int): EditText {
        val e = EditText(this)
        e.hint = hintText
        e.setHintTextColor(MUTED)
        e.setTextColor(TEXT)
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (phone) 16f else 20f)
        e.setSingleLine(true)
        e.inputType = type
        e.background = focusBg(FIELD, FIELD_FOCUS)
        e.setPadding(dp(16), dp(12), dp(16), dp(12))
        e.imeOptions = EditorInfo.IME_ACTION_NEXT
        e.setShowSoftInputOnFocus(false)
        e.setOnClickListener { showKeyboard(e) }
        e.setOnFocusChangeListener { v, hasFocus -> if (!hasFocus) hideKeyboard(v) }
        return e
    }

    private fun showKeyboard(v: View) {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(v, 0)
    }

    private fun hideKeyboard(v: View) {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(v.windowToken, 0)
    }

    private fun show(s: State) {
        state = s
        loginView.visibility = if (s == State.LOGIN) View.VISIBLE else View.GONE
        browseView.visibility = if (s == State.BROWSE || s == State.EPISODES) View.VISIBLE else View.GONE
        playerLayer.visibility = if (s == State.PLAYER) View.VISIBLE else View.GONE
        if (s == State.LOGIN) {
            if (etServer.text.isEmpty()) etServer.requestFocus() else btnLogin.requestFocus()
        }
    }

    // ------------------------------------------------------------ pantalla de acceso
    private fun buildLogin() {
        loginView = LinearLayout(this)
        loginView.orientation = LinearLayout.VERTICAL
        loginView.gravity = Gravity.CENTER

        val title = TextView(this)
        title.text = "Mi IPTV"
        title.setTextColor(ACCENT)
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (phone) 30f else 36f)
        title.gravity = Gravity.CENTER

        etServer = newEdit("Servidor (http://servidor:puerto)", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        etUser = newEdit("Usuario", InputType.TYPE_CLASS_TEXT)
        etPass = newEdit("Contraseña", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        etPass.imeOptions = EditorInfo.IME_ACTION_DONE
        etPass.setOnEditorActionListener { _, _, _ ->
            hideKeyboard(etPass)
            doLogin()
            true
        }
        btnLogin = newButton("Entrar") { doLogin() }
        styleBtn(btnLogin, true)

        loginMsg = TextView(this)
        loginMsg.setTextColor(MUTED)
        loginMsg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        loginMsg.gravity = Gravity.CENTER

        val w = minOf(dp(560), resources.displayMetrics.widthPixels - dp(48))
        fun lp(top: Int): LinearLayout.LayoutParams {
            val p = LinearLayout.LayoutParams(w, WRAP)
            p.topMargin = dp(top)
            return p
        }
        loginView.addView(title, lp(0))
        loginView.addView(etServer, lp(28))
        loginView.addView(etUser, lp(12))
        loginView.addView(etPass, lp(12))
        loginView.addView(btnLogin, lp(20))
        loginView.addView(loginMsg, lp(16))
    }

    private fun errText(e: Exception): String =
        if (e is org.json.JSONException) "respuesta no válida del servidor (¿dirección correcta?)"
        else (e.message ?: e.javaClass.simpleName)

    private fun doLogin() {
        var base = etServer.text.toString().trim().trimEnd('/')
        val u = etUser.text.toString().trim()
        val p = etPass.text.toString()
        if (base.isEmpty() || u.isEmpty() || p.isEmpty()) {
            loginMsg.text = "Completa servidor, usuario y contraseña."
            return
        }
        if (!base.startsWith("http://", true) && !base.startsWith("https://", true)) base = "http://" + base
        val c = Cfg(base, u, p)
        loginMsg.text = "Conectando…"
        btnLogin.isEnabled = false
        Thread {
            try {
                Api.login(c)
                val live = Api.live(c)
                ui.post { onLoggedIn(c, live) }
            } catch (e: Exception) {
                ui.post {
                    btnLogin.isEnabled = true
                    loginMsg.text = "No se pudo conectar: " + errText(e)
                    show(State.LOGIN)
                }
            }
        }.start()
    }

    private fun onLoggedIn(c: Cfg, live: List<Item>) {
        cfg = c
        getSharedPreferences("iptv", MODE_PRIVATE).edit()
            .putString("server", c.base).putString("user", c.user).putString("pass", c.pass).apply()
        cache.clear()
        cache[Mode.LIVE] = live
        btnLogin.isEnabled = true
        loginMsg.text = ""
        setMode(Mode.LIVE)
    }

    private fun logout() {
        exo.stop()
        cache.clear()
        loginMsg.text = ""
        show(State.LOGIN)
    }

    // ------------------------------------------------------------ explorador
    private inner class RowAdapter : BaseAdapter() {
        private var rows: List<String> = emptyList()

        fun setRows(r: List<String>) {
            rows = r
            notifyDataSetChanged()
        }

        override fun getCount(): Int = rows.size
        override fun getItem(position: Int): Any = rows[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val t: TextView
            if (convertView is TextView) {
                t = convertView
            } else {
                t = TextView(this@MainActivity)
                t.setTextColor(TEXT)
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (phone) 16f else 22f)
                t.setPadding(dp(if (phone) 12 else 20), dp(if (phone) 12 else 14), dp(if (phone) 12 else 20), dp(if (phone) 12 else 14))
                t.maxLines = 1
                t.ellipsize = TextUtils.TruncateAt.END
            }
            t.text = rows[position]
            return t
        }
    }

    private inner class GridAdapter : BaseAdapter() {
        private var data: List<Item> = emptyList()

        fun setItems(l: List<Item>) {
            data = l
            notifyDataSetChanged()
        }

        override fun getCount(): Int = data.size
        override fun getItem(position: Int): Any = data[position]
        override fun getItemId(position: Int): Long = position.toLong()

        private fun buildCell(): LinearLayout {
            val ctx = this@MainActivity
            val cell = LinearLayout(ctx)
            cell.orientation = LinearLayout.VERTICAL
            cell.layoutParams = AbsListView.LayoutParams(MATCH, dp(if (phone) 215 else 300))
            cell.setPadding(dp(4), dp(4), dp(4), dp(4))
            val frame = FrameLayout(ctx)
            val iv = ImageView(ctx)
            iv.scaleType = ImageView.ScaleType.CENTER_CROP
            iv.setBackgroundColor(HOVER)
            frame.addView(iv, FrameLayout.LayoutParams(MATCH, MATCH))
            val pb = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal)
            pb.max = 1000
            pb.progressTintList = ColorStateList.valueOf(ACCENT)
            pb.progressBackgroundTintList = ColorStateList.valueOf(LINE)
            frame.addView(pb, FrameLayout.LayoutParams(MATCH, dp(6), Gravity.BOTTOM))
            cell.addView(frame, LinearLayout.LayoutParams(MATCH, dp(if (phone) 160 else 236)))
            val tv = TextView(ctx)
            tv.setTextColor(TEXT)
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (phone) 13f else 15f)
            tv.maxLines = 2
            tv.ellipsize = TextUtils.TruncateAt.END
            tv.setPadding(dp(2), dp(6), dp(2), 0)
            cell.addView(tv, LinearLayout.LayoutParams(MATCH, WRAP))
            return cell
        }

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val cell: LinearLayout = if (convertView is LinearLayout) convertView else buildCell()
            val frame = cell.getChildAt(0) as FrameLayout
            val iv = frame.getChildAt(0) as ImageView
            val pb = frame.getChildAt(1) as ProgressBar
            val tv = cell.getChildAt(1) as TextView
            val item = data[position]
            val watched = mode == Mode.MOVIE && store.getBoolean("w_m_" + item.id, false)
            tv.text = (if (watched) "✓ " else "") + item.name
            if (item.img.startsWith("http")) {
                Glide.with(this@MainActivity).load(item.img).override(dp(200), dp(280)).centerCrop().into(iv)
            } else {
                Glide.with(this@MainActivity).clear(iv)
                iv.setImageDrawable(null)
            }
            val frac = if (mode == Mode.MOVIE) progressOf("m_" + item.id) else if (mode == Mode.RECENT) progressOf(item.id) else 0
            pb.progress = frac
            pb.visibility = if (frac > 0) View.VISIBLE else View.GONE
            return cell
        }
    }

    private fun buildBrowse() {
        browseView = LinearLayout(this)
        browseView.orientation = LinearLayout.VERTICAL
        if (phone) browseView.setPadding(dp(10), dp(10), dp(10), dp(6)) else browseView.setPadding(dp(40), dp(24), dp(40), dp(16))

        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        val title = TextView(this)
        title.text = "Mi IPTV"
        title.setTextColor(ACCENT)
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (phone) 22f else 28f)
        status = TextView(this)
        status.setTextColor(MUTED)
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (phone) 12f else 16f)
        status.maxLines = 1
        status.ellipsize = TextUtils.TruncateAt.END
        status.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        status.setPadding(dp(16), 0, dp(16), 0)
        val logoutBtn = newButton(if (phone) "⚙" else "⚙ Opciones") { showOptions() }
        header.addView(title)
        header.addView(status, LinearLayout.LayoutParams(0, WRAP, 1f))
        header.addView(logoutBtn)

        filterBar = LinearLayout(this)
        filterBar.orientation = if (phone) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        filterBar.gravity = Gravity.CENTER_VERTICAL
        val tabsRow = LinearLayout(this)
        tabsRow.orientation = LinearLayout.HORIZONTAL
        tabsRow.gravity = Gravity.CENTER_VERTICAL
        for (m in Mode.values()) {
            val b = newButton(m.label) { setMode(m) }
            tabBtns[m] = b
            val p = LinearLayout.LayoutParams(WRAP, WRAP)
            p.rightMargin = dp(8)
            tabsRow.addView(b, p)
        }
        btnCat = newButton("Todas las categorías") { pickCategory() }
        val pc = LinearLayout.LayoutParams(WRAP, WRAP)
        pc.rightMargin = dp(8)
        tabsRow.addView(btnCat, pc)
        if (phone) {
            val hs = HorizontalScrollView(this)
            hs.isHorizontalScrollBarEnabled = false
            hs.addView(tabsRow)
            filterBar.addView(hs, LinearLayout.LayoutParams(MATCH, WRAP))
        } else {
            filterBar.addView(tabsRow, LinearLayout.LayoutParams(WRAP, WRAP))
        }

        etSearch = newEdit("Buscar", InputType.TYPE_CLASS_TEXT)
        etSearch.imeOptions = EditorInfo.IME_ACTION_DONE
        etSearch.setOnEditorActionListener { _, _, _ ->
            hideKeyboard(etSearch)
            activeView().requestFocus()
            true
        }
        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                refilter()
            }
        })
        if (phone) {
            val ps = LinearLayout.LayoutParams(MATCH, WRAP)
            ps.topMargin = dp(6)
            filterBar.addView(etSearch, ps)
        } else {
            filterBar.addView(etSearch, LinearLayout.LayoutParams(0, WRAP, 1f))
        }

        list = ListView(this)
        list.adapter = rowAdapter
        list.divider = ColorDrawable(LINE)
        list.dividerHeight = 1
        list.setSelector(ColorDrawable(Color.parseColor("#553ec1b0")))
        list.isFocusable = true
        list.setOnItemClickListener { _, _, pos, _ -> onRowClick(pos) }

        browseView.addView(header)
        val pf = LinearLayout.LayoutParams(MATCH, WRAP)
        pf.topMargin = dp(12)
        browseView.addView(filterBar, pf)
        val pl = LinearLayout.LayoutParams(MATCH, 0, 1f)
        pl.topMargin = dp(12)
        browseView.addView(list, pl)

        grid = GridView(this)
        grid.adapter = gridAdapter
        grid.numColumns = GridView.AUTO_FIT
        grid.columnWidth = dp(if (phone) 105 else 170)
        grid.stretchMode = GridView.STRETCH_COLUMN_WIDTH
        grid.horizontalSpacing = dp(if (phone) 8 else 14)
        grid.verticalSpacing = dp(if (phone) 8 else 14)
        grid.isFocusable = true
        val sel = GradientDrawable()
        sel.setColor(Color.TRANSPARENT)
        sel.setStroke(dp(4), ACCENT)
        sel.cornerRadius = dp(6).toFloat()
        grid.setSelector(sel)
        grid.setDrawSelectorOnTop(true)
        grid.setOnItemClickListener { _, _, pos, _ -> onRowClick(pos) }
        grid.setOnItemLongClickListener { _, _, pos, _ ->
            val it = visible.getOrNull(pos)
            if (mode == Mode.RECENT && it != null) {
                AlertDialog.Builder(this)
                    .setTitle("Quitar de Continuar")
                    .setMessage(it.name)
                    .setPositiveButton("Quitar") { _, _ ->
                        store.edit().remove("r_" + it.id).remove("p_" + it.id).remove("d_" + it.id).apply()
                        applyItems(recentItems())
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
                true
            } else false
        }
        grid.visibility = View.GONE
        val pg = LinearLayout.LayoutParams(MATCH, 0, 1f)
        pg.topMargin = dp(12)
        browseView.addView(grid, pg)
    }

    private fun setMode(m: Mode) {
        mode = m
        category = null
        episodesOpen = false
        filterBar.visibility = View.VISIBLE
        btnCat.text = "Todas las categorías"
        for ((k, b) in tabBtns) styleBtn(b, k == m)
        show(State.BROWSE)
        applyView()
        etSearch.setText("")
        if (m == Mode.RECENT) {
            applyItems(recentItems())
            if (items.isEmpty()) status.text = "Aún no hay nada a medias. Lo que dejes empezado aparecerá aquí."
            activeView().requestFocus()
            return
        }
        val cached = cache[m]
        if (cached != null) {
            applyItems(cached)
            activeView().requestFocus()
            return
        }
        applyItems(emptyList())
        val c = cfg ?: return
        status.text = "Cargando " + m.label.lowercase() + "…"
        Thread {
            try {
                val res = if (m == Mode.MOVIE) Api.vod(c) else Api.series(c)
                ui.post {
                    cache[m] = res
                    if (mode == m) {
                        applyItems(res)
                        activeView().requestFocus()
                    }
                }
            } catch (e: Exception) {
                ui.post { if (mode == m) status.text = "No se pudo cargar: " + errText(e) }
            }
        }.start()
    }

    private fun applyItems(l: List<Item>) {
        items = l
        refilter()
    }

    private fun refilter() {
        if (episodesOpen) return
        val q = etSearch.text.toString().trim().lowercase()
        val cat = category
        val match = items.filter {
            (cat == null || it.group == cat) && (q.isEmpty() || it.name.lowercase().contains(q))
        }
        visible = if (match.size > MAX_ROWS) match.subList(0, MAX_ROWS) else match
        rowAdapter.setRows(visible.map { it.name })
        gridAdapter.setItems(visible)
        status.text = if (match.size > MAX_ROWS)
            mode.label + ": " + MAX_ROWS + " de " + match.size + " (usa el buscador)"
        else
            mode.label + ": " + match.size
    }

    private fun pickCategory() {
        val groups = items.map { it.group }.filter { it.isNotEmpty() }.distinct().sorted()
        if (groups.isEmpty()) return
        val labels = (listOf("Todas las categorías") + groups).toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Categoría")
            .setItems(labels) { _, which ->
                category = if (which == 0) null else groups[which - 1]
                btnCat.text = labels[which]
                refilter()
                list.requestFocus()
            }
            .show()
    }

    private fun onRowClick(pos: Int) {
        if (episodesOpen) {
            val ep = episodes.getOrNull(pos) ?: return
            playingLive = false
            pendingMeta = JSONObject().put("kind", "episode").put("id", ep.id).put("series", seriesName)
                .put("img", seriesImg).put("season", ep.season).put("num", ep.num).put("title", ep.title)
                .put("ext", ep.url.substringAfterLast('.', "mp4"))
            startMedia(ep.url, seriesName + " · T" + ep.season + " E" + ep.num + " · " + ep.title, false, "e_" + ep.id)
            return
        }
        val item = visible.getOrNull(pos) ?: return
        when (mode) {
            Mode.LIVE -> {
                liveList = visible
                liveIndex = pos
                playLive()
            }
            Mode.MOVIE -> showDetail(item, false)
            Mode.SERIES -> showDetail(item, true)
            Mode.RECENT -> playRecent(item)
        }
    }

    private fun openSeries(item: Item) {
        val c = cfg ?: return
        status.text = "Cargando episodios…"
        savedPos = activeView().selectedItemPosition
        Thread {
            try {
                val eps = Api.episodes(c, item.id)
                ui.post { showEpisodes(item, eps) }
            } catch (e: Exception) {
                ui.post { status.text = "No se pudieron cargar los episodios: " + errText(e) }
            }
        }.start()
    }

    private fun showEpisodes(item: Item, eps: List<Episode>) {
        if (eps.isEmpty()) {
            status.text = "Esta serie no tiene episodios disponibles."
            return
        }
        seriesName = item.name
        seriesImg = item.img
        episodes = eps
        episodesOpen = true
        applyView()
        filterBar.visibility = View.GONE
        rowAdapter.setRows(episodeRows())
        status.text = item.name + " · " + eps.size + " episodios (Atrás para volver)"
        show(State.EPISODES)
        list.requestFocus()
        // se coloca en el primer episodio que aún no has terminado
        val first = eps.indexOfFirst { !store.getBoolean("w_e_" + it.id, false) }
        list.setSelection(if (first < 0) 0 else first)
    }

    private fun closeEpisodes() {
        episodesOpen = false
        applyView()
        filterBar.visibility = View.VISIBLE
        refilter()
        show(State.BROWSE)
        activeView().requestFocus()
        activeView().setSelection(savedPos)
    }

    // ------------------------------------------------------------ vista activa y progreso guardado
    private fun applyView() {
        val useList = mode == Mode.LIVE || episodesOpen
        list.visibility = if (useList) View.VISIBLE else View.GONE
        grid.visibility = if (useList) View.GONE else View.VISIBLE
    }

    private fun activeView(): AbsListView = if (mode == Mode.LIVE || episodesOpen) list else grid

    private fun fmtMs(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec)
        else String.format(Locale.US, "%d:%02d", m, sec)
    }

    private fun progressOf(key: String): Int {
        val p = store.getLong("p_" + key, 0L)
        val d = store.getLong("d_" + key, 0L)
        return if (p > 0L && d > 0L) (p * 1000 / d).toInt().coerceIn(0, 1000) else 0
    }

    private fun saveProgress() {
        val key = currentKey ?: return
        if (playingLive) return
        val pos = exo.currentPosition
        val dur = exo.duration
        if (dur <= 0L || dur == C.TIME_UNSET) return
        val e = store.edit()
        if (dur - pos < 30000L) {
            e.remove("p_" + key).remove("d_" + key).remove("r_" + key).putBoolean("w_" + key, true)
        } else if (pos > 5000L) {
            e.putLong("p_" + key, pos).putLong("d_" + key, dur)
            val m = curMeta
            if (m != null) e.putString("r_" + key, m.put("ts", System.currentTimeMillis()).toString())
        }
        e.apply()
    }

    private fun episodeRows(): List<String> = episodes.map { ep ->
        val key = "e_" + ep.id
        var label = "T" + ep.season + " · E" + ep.num + " · " + ep.title
        val pos = store.getLong("p_" + key, 0L)
        if (pos > 0L) label += "   ▶ " + fmtMs(pos)
        else if (store.getBoolean("w_" + key, false)) label += "   ✓"
        label
    }

    // ------------------------------------------------------------ reproductor
    private fun buildPlayer() {
        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent("VLC/3.0.20 LibVLC/3.0.20")
        exo = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(http))
            .build()
        exo.addListener(object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) {
                if (playingLive) return
                try {
                    val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
                    if (audio.isNotEmpty() && audio.none { it.isSelected }) {
                        val mime = audio[0].getTrackFormat(0).sampleMimeType ?: "desconocido"
                        infoExtra = "Sin audio: formato no compatible (" + mime.removePrefix("audio/") + ")."
                        showInfo()
                        ui.removeCallbacks(hideInfo)
                    }
                } catch (e: Exception) {
                    // el aviso es solo informativo
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (playingLive && !altTried && curUrl.endsWith(".m3u8") && error.errorCode < 4000) {
                    altTried = true
                    infoExtra = "Probando otro formato…"
                    showInfo()
                    exo.setMediaItem(MediaItem.fromUri(curUrl.removeSuffix(".m3u8") + ".ts"))
                    exo.prepare()
                    exo.playWhenReady = true
                    return
                }
                if (error.errorCode in 4000..4999) {
                    infoExtra = "Tu dispositivo no puede reproducir este vídeo (formato 4K/HEVC no compatible). " +
                        "Prueba la versión HD del canal."
                    showInfo()
                    ui.removeCallbacks(hideInfo)
                    return
                }
                val code = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
                var detail = error.errorCodeName
                if (code != null) detail += ", HTTP " + code
                else if (error.cause?.message != null) detail += ", " + error.cause?.message
                infoExtra = "No se pudo reproducir (" + detail + ")."
                showInfo()
                ui.removeCallbacks(hideInfo)
            }
        })

        playerView = PlayerView(this)
        playerView.player = exo
        playerView.useController = false
        playerView.isFocusable = true
        playerView.setBackgroundColor(Color.BLACK)
        playerView.setOnTouchListener { v, ev ->
            if (playingLive && state == State.PLAYER) {
                if (ev.action == MotionEvent.ACTION_UP) {
                    val x = ev.x / v.width
                    if (x < 0.25f) zap(-1) else if (x > 0.75f) zap(1) else showInfo()
                }
                true
            } else false
        }

        infoText = TextView(this)
        infoText.setTextColor(TEXT)
        infoText.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (phone) 15f else 22f)
        infoText.setBackgroundColor(Color.parseColor("#CC0d1117"))
        infoText.setPadding(dp(24), dp(16), dp(24), dp(16))
        infoText.visibility = View.GONE

        playerLayer = FrameLayout(this)
        playerLayer.setBackgroundColor(Color.BLACK)
        playerLayer.addView(playerView, FrameLayout.LayoutParams(MATCH, MATCH))
        val lp = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.START)
        lp.setMargins(dp(if (phone) 16 else 40), 0, 0, dp(if (phone) 24 else 40))
        playerLayer.addView(infoText, lp)
    }

    private fun hhmm(ts: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts * 1000))

    private fun showInfo() {
        infoText.text = if (infoExtra.isEmpty()) infoBase else infoBase + "\n" + infoExtra
        infoText.visibility = View.VISIBLE
        ui.removeCallbacks(hideInfo)
        ui.postDelayed(hideInfo, 6000)
    }

    private fun refreshLists() {
        if (episodesOpen) rowAdapter.setRows(episodeRows())
        else if (mode == Mode.RECENT) applyItems(recentItems())
        else gridAdapter.notifyDataSetChanged()
    }

    // ------------------------------------------------------------ continuar viendo
    private fun recentItems(): List<Item> {
        val c = cfg ?: return emptyList()
        val rows = ArrayList<Pair<Long, Item>>()
        for ((k, v) in store.all) {
            if (!k.startsWith("r_") || v !is String) continue
            val key = k.substring(2)
            if (store.getLong("p_" + key, 0L) <= 0L) continue
            try {
                val m = JSONObject(v)
                val movie = m.optString("kind") == "movie"
                val name = if (movie) m.optString("name")
                else m.optString("series") + " · T" + m.optString("season") + " E" + m.optString("num")
                val url = Api.mediaUrl(c, if (movie) "movie" else "series", m.optString("id"), m.optString("ext").ifEmpty { "mp4" })
                rows.add(Pair(m.optLong("ts"), Item(key, name, "", url, m.optString("img"))))
            } catch (e: Exception) {
                // entrada dañada: se ignora
            }
        }
        return rows.sortedByDescending { it.first }.map { it.second }.take(60)
    }

    private fun playRecent(item: Item) {
        val m = try { JSONObject(store.getString("r_" + item.id, "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        val title = if (m.optString("kind") == "movie") item.name else item.name + " · " + m.optString("title")
        playingLive = false
        pendingMeta = m
        startMedia(item.url, title, false, item.id)
    }

    // ------------------------------------------------------------ ficha con sinopsis y recomendaciones
    private fun similarTo(item: Item, genre: String, series: Boolean): List<Item> {
        val pool = cache[if (series) Mode.SERIES else Mode.MOVIE] ?: return emptyList()
        val rnd = java.util.Random(item.id.hashCode().toLong())
        val token = Regex("[\\p{L}\\d]{5,}").find(item.name)?.value?.lowercase()
        val franchise = if (token == null) emptyList() else
            pool.filter { it.id != item.id && it.img.startsWith("http") && it.name.lowercase().contains(token) }.take(6)
        val same = pool.filter { it.id != item.id && it.group == item.group && it.img.startsWith("http") }.shuffled(rnd).take(14)
        val words = genre.lowercase().split(',', '/', '|', ';').map { it.trim() }.filter { it.length >= 4 }
        val byGenre = if (words.isEmpty()) emptyList() else
            pool.filter { it.id != item.id && it.group != item.group && it.img.startsWith("http") &&
                words.any { w -> it.group.lowercase().contains(w) } }.shuffled(rnd).take(10)
        return (franchise + same + byGenre).distinctBy { it.id }.take(14)
    }

    private fun fillSimilar(box: LinearLayout, row: LinearLayout, item: Item, genre: String, series: Boolean) {
        row.removeAllViews()
        val list = similarTo(item, genre, series)
        box.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        for (s in list) {
            val cell = LinearLayout(this)
            cell.orientation = LinearLayout.VERTICAL
            cell.isFocusable = true
            cell.isClickable = true
            cell.background = focusBg(Color.TRANSPARENT, FIELD_FOCUS)
            cell.setPadding(dp(3), dp(3), dp(3), dp(3))
            val iv = ImageView(this)
            iv.scaleType = ImageView.ScaleType.CENTER_CROP
            iv.setBackgroundColor(HOVER)
            Glide.with(this).load(s.img).override(dp(160), dp(230)).centerCrop().into(iv)
            cell.addView(iv, LinearLayout.LayoutParams(dp(if (phone) 100 else 140), dp(if (phone) 150 else 210)))
            val t = TextView(this)
            t.text = s.name
            t.setTextColor(TEXT)
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            t.maxLines = 2
            t.ellipsize = TextUtils.TruncateAt.END
            cell.addView(t, LinearLayout.LayoutParams(dp(if (phone) 100 else 140), WRAP))
            cell.setOnClickListener { showDetail(s, series) }
            val lp = LinearLayout.LayoutParams(WRAP, WRAP)
            lp.rightMargin = dp(8)
            row.addView(cell, lp)
        }
    }

    private fun showDetail(item: Item, series: Boolean) {
        val c = cfg ?: return
        val prev = detail
        detail = null
        prev?.dismiss()
        val dlg = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        detail = dlg
        val pad = dp(if (phone) 14 else 40)

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(BG)
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        scroll.addView(col, ViewGroup.LayoutParams(MATCH, WRAP))

        val bf = FrameLayout(this)
        bf.setBackgroundColor(HOVER)
        val backdrop = ImageView(this)
        backdrop.scaleType = ImageView.ScaleType.CENTER_CROP
        bf.addView(backdrop, FrameLayout.LayoutParams(MATCH, MATCH))
        val close = newButton("✕") { dlg.dismiss() }
        val cl = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END)
        cl.setMargins(0, dp(10), dp(10), 0)
        bf.addView(close, cl)
        col.addView(bf, LinearLayout.LayoutParams(MATCH, dp(if (phone) 150 else 230)))

        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        body.setPadding(pad, dp(14), pad, dp(24))
        col.addView(body, LinearLayout.LayoutParams(MATCH, WRAP))

        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        val poster = ImageView(this)
        poster.scaleType = ImageView.ScaleType.CENTER_CROP
        poster.setBackgroundColor(HOVER)
        if (item.img.startsWith("http")) Glide.with(this).load(item.img).override(dp(260), dp(380)).centerCrop().into(poster)
        top.addView(poster, LinearLayout.LayoutParams(dp(if (phone) 105 else 170), dp(if (phone) 155 else 255)))
        val head = LinearLayout(this)
        head.orientation = LinearLayout.VERTICAL
        head.setPadding(dp(14), 0, 0, 0)
        val title = TextView(this)
        title.text = item.name
        title.setTextColor(TEXT)
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (phone) 20f else 28f)
        title.setTypeface(null, android.graphics.Typeface.BOLD)
        val meta = TextView(this)
        meta.setTextColor(ACCENT)
        meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (phone) 13f else 16f)
        meta.setPadding(0, dp(6), 0, 0)
        head.addView(title)
        head.addView(meta)
        top.addView(head, LinearLayout.LayoutParams(0, WRAP, 1f))
        body.addView(top)

        val plot = TextView(this)
        plot.text = "Cargando sinopsis…"
        plot.setTextColor(TEXT)
        plot.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (phone) 15f else 18f)
        plot.setLineSpacing(0f, 1.15f)
        plot.setPadding(0, dp(16), 0, dp(4))
        body.addView(plot)

        val buttons = LinearLayout(this)
        buttons.orientation = LinearLayout.HORIZONTAL
        buttons.setPadding(0, dp(12), 0, dp(8))
        val key = "m_" + item.id
        val resume = if (series) 0L else store.getLong("p_" + key, 0L)
        val main = newButton(
            if (series) "▶ Ver episodios"
            else if (resume > 0L) "▶ Continuar (" + fmtMs(resume) + ")" else "▶ Reproducir"
        ) {
            dlg.dismiss()
            if (series) {
                openSeries(item)
            } else {
                playingLive = false
                pendingMeta = JSONObject().put("kind", "movie").put("id", item.id).put("name", item.name)
                    .put("img", item.img).put("ext", item.url.substringAfterLast('.', "mp4"))
                startMedia(item.url, item.name, false, key)
            }
        }
        styleBtn(main, true)
        buttons.addView(main)
        if (resume > 0L) {
            val fromStart = newButton("Desde el inicio") {
                store.edit().remove("p_" + key).remove("d_" + key).remove("r_" + key).apply()
                dlg.dismiss()
                playingLive = false
                pendingMeta = JSONObject().put("kind", "movie").put("id", item.id).put("name", item.name)
                    .put("img", item.img).put("ext", item.url.substringAfterLast('.', "mp4"))
                startMedia(item.url, item.name, false, key)
            }
            val lpb = LinearLayout.LayoutParams(WRAP, WRAP)
            lpb.leftMargin = dp(8)
            buttons.addView(fromStart, lpb)
        }
        body.addView(buttons)

        val simBox = LinearLayout(this)
        simBox.orientation = LinearLayout.VERTICAL
        val simLabel = TextView(this)
        simLabel.text = if (series) "Series parecidas" else "Películas parecidas"
        simLabel.setTextColor(TEXT)
        simLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (phone) 17f else 20f)
        simLabel.setTypeface(null, android.graphics.Typeface.BOLD)
        simLabel.setPadding(0, dp(14), 0, dp(8))
        simBox.addView(simLabel)
        val hs = HorizontalScrollView(this)
        hs.isHorizontalScrollBarEnabled = false
        val simRow = LinearLayout(this)
        simRow.orientation = LinearLayout.HORIZONTAL
        hs.addView(simRow)
        simBox.addView(hs)
        body.addView(simBox)
        fillSimilar(simBox, simRow, item, "", series)

        dlg.setContentView(scroll)
        dlg.setOnDismissListener { if (detail === dlg) detail = null }
        dlg.show()
        main.requestFocus()

        Thread {
            val info = try {
                if (series) Api.seriesInfo(c, item.id) else Api.vodInfo(c, item.id)
            } catch (e: Exception) {
                null
            }
            ui.post {
                if (detail !== dlg) return@post
                plot.text = if (info != null && info.plot.isNotEmpty()) info.plot else "Sin sinopsis disponible."
                if (info != null) {
                    val parts = listOf(info.year, info.duration, if (info.rating.isNotEmpty() && info.rating != "0") "★ " + info.rating else "", info.genre)
                        .filter { it.isNotEmpty() }
                    meta.text = parts.joinToString("  ·  ")
                    if (info.backdrop.startsWith("http")) {
                        Glide.with(this).load(info.backdrop).centerCrop().into(backdrop)
                    }
                    if (info.genre.isNotEmpty()) fillSimilar(simBox, simRow, item, info.genre, series)
                }
            }
        }.start()
    }

    private fun useExternal(): Boolean = store.getBoolean("ext", phone)

    private fun externalPackage(): String? {
        for (pkg in listOf("is.xyz.mpv", "org.videolan.vlc")) {
            try {
                packageManager.getPackageInfo(pkg, 0)
                return pkg
            } catch (e: Exception) {
                // no instalado
            }
        }
        return null
    }

    private fun startMedia(url: String, title: String, live: Boolean, key: String? = null) {
        curMeta = pendingMeta
        pendingMeta = null
        if (!live && key != null && useExternal()) {
            if (playExternal(url, title, key)) return
            AlertDialog.Builder(this)
                .setTitle("Falta un reproductor")
                .setMessage("Para ver todos los formatos (mkv, HEVC, audio raro…) instala mpv, gratis en Google Play. " +
                    "También vale VLC.")
                .setPositiveButton("Instalar mpv") { _, _ -> openStore("is.xyz.mpv") }
                .setNeutralButton("VLC") { _, _ -> openStore("org.videolan.vlc") }
                .setNegativeButton("Usar el interno") { _, _ -> startInternal(url, title, live, key) }
                .show()
            return
        }
        startInternal(url, title, live, key)
    }

    private fun openStore(pkg: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + pkg)))
        } catch (e: Exception) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=" + pkg)))
            } catch (e2: Exception) {
                Toast.makeText(this, "No se pudo abrir la tienda", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun playExternal(url: String, title: String, key: String): Boolean {
        val pkg = externalPackage() ?: return false
        val resume = store.getLong("p_" + key, 0L)
        val i = Intent(Intent.ACTION_VIEW)
        i.setPackage(pkg)
        i.setDataAndType(Uri.parse(url), "video/*")
        i.putExtra("title", title)
        if (pkg == "is.xyz.mpv") {
            if (resume > 0L) i.putExtra("position", resume.toInt())
            i.putExtra("headers", arrayOf("User-Agent", "VLC/3.0.20 LibVLC/3.0.20"))
        } else {
            if (resume > 0L) i.putExtra("position", resume) else i.putExtra("from_start", true)
        }
        extKey = key
        extPkg = pkg
        extMeta = curMeta
        currentKey = null
        return try {
            extLauncher.launch(i)
            if (resume > 0L) Toast.makeText(this, "Retomando en " + fmtMs(resume), Toast.LENGTH_SHORT).show()
            true
        } catch (e: ActivityNotFoundException) {
            extKey = null
            false
        }
    }

    private fun numExtra(d: Intent, k: String): Long {
        return when (val v = d.extras?.get(k)) {
            is Int -> v.toLong()
            is Long -> v
            is Double -> v.toLong()
            is Float -> v.toLong()
            else -> -1L
        }
    }

    private fun onExtResult(res: ActivityResult) {
        val key = extKey ?: return
        extKey = null
        val d = res.data
        if (d != null) {
            var pos: Long
            var dur: Long
            if (extPkg == "is.xyz.mpv") {
                pos = numExtra(d, "position")
                dur = numExtra(d, "duration")
            } else {
                pos = numExtra(d, "extra_position")
                dur = numExtra(d, "extra_duration")
            }
            if (dur in 1L..29999L) { // por si el reproductor devuelve segundos
                dur *= 1000L
                if (pos > 0L) pos *= 1000L
            }
            if (dur > 0L && pos >= 0L) {
                val e = store.edit()
                if (dur - pos < 30000L) {
                    e.remove("p_" + key).remove("d_" + key).remove("r_" + key).putBoolean("w_" + key, true)
                } else if (pos > 5000L) {
                    e.putLong("p_" + key, pos).putLong("d_" + key, dur)
                    val m = extMeta
                    if (m != null) e.putString("r_" + key, m.put("ts", System.currentTimeMillis()).toString())
                }
                e.apply()
            }
        }
        refreshLists()
    }

    private fun showOptions() {
        val ext = useExternal()
        val labels = arrayOf(
            "Reproductor de películas y series: " + (if (ext) "externo (mpv/VLC)" else "interno") + "  — cambiar",
            "Cambiar cuenta"
        )
        AlertDialog.Builder(this)
            .setTitle("Opciones")
            .setItems(labels) { _, which ->
                if (which == 0) {
                    store.edit().putBoolean("ext", !ext).apply()
                    Toast.makeText(this,
                        if (!ext) "Ahora se usará mpv o VLC" else "Ahora se usará el reproductor interno",
                        Toast.LENGTH_SHORT).show()
                } else logout()
            }
            .show()
    }

    private fun startInternal(url: String, title: String, live: Boolean, key: String? = null) {
        playerView.useController = !live
        currentKey = if (live) null else key
        curUrl = url
        altTried = false
        val ext = url.substringAfterLast('.', "").uppercase()
        infoBase = if (!live && ext.length in 2..4) title + "  [" + ext + "]" else title
        infoExtra = ""
        show(State.PLAYER)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val resume = if (key != null && !live) store.getLong("p_" + key, 0L) else 0L
        if (resume > 0L) {
            exo.setMediaItem(MediaItem.fromUri(url), resume)
            infoExtra = "Reanudando desde " + fmtMs(resume)
        } else {
            exo.setMediaItem(MediaItem.fromUri(url))
        }
        exo.prepare()
        exo.playWhenReady = true
        playerView.requestFocus()
        showInfo()
        ui.removeCallbacks(saveTick)
        if (!live) ui.postDelayed(saveTick, 10000)
    }

    private fun playLive() {
        val item = liveList.getOrNull(liveIndex) ?: return
        playingLive = true
        startMedia(item.url, (liveIndex + 1).toString() + ". " + item.name, true)
        loadEpg(item)
    }

    private fun zap(dir: Int) {
        if (liveList.isEmpty()) return
        liveIndex = (liveIndex + dir + liveList.size) % liveList.size
        playLive()
    }

    private fun loadEpg(item: Item) {
        val c = cfg ?: return
        epgToken++
        val tok = epgToken
        Thread {
            val progs = try {
                Api.epg(c, item.id)
            } catch (e: Exception) {
                emptyList<Prog>()
            }
            ui.post {
                if (tok == epgToken && state == State.PLAYER) {
                    infoExtra = epgText(progs)
                    showInfo()
                }
            }
        }.start()
    }

    private fun epgText(progs: List<Prog>): String {
        val now = System.currentTimeMillis() / 1000
        val upcoming = progs.filter { it.stop > now }.take(4)
        if (upcoming.isEmpty()) return "Sin guía para este canal"
        return upcoming.joinToString("\n") { p ->
            if (p.start <= now) "Ahora  " + p.title + "  (hasta " + hhmm(p.stop) + ")"
            else hhmm(p.start) + "  " + p.title
        }
    }

    private fun closePlayer() {
        saveProgress()
        ui.removeCallbacks(saveTick)
        exo.stop()
        exo.clearMediaItems()
        ui.removeCallbacks(hideInfo)
        epgToken++
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val pos = activeView().selectedItemPosition
        refreshLists()
        show(if (episodesOpen) State.EPISODES else State.BROWSE)
        activeView().requestFocus()
        if (pos >= 0) activeView().setSelection(pos)
    }

    // ------------------------------------------------------------ mando a distancia
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (state == State.PLAYER && playingLive && event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> {
                    zap(1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                    zap(-1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MENU -> {
                    showInfo()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    exo.playWhenReady = !exo.playWhenReady
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }


    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        when (state) {
            State.PLAYER -> closePlayer()
            State.EPISODES -> closeEpisodes()
            else -> super.onBackPressed()
        }
    }
}
