package com.randall.ubuntulauncher

import android.app.Activity
import android.content.Context
import android.content.Intent
import java.text.Normalizer

// ============================================================
//  Comando "run": buscar y abrir aplicaciones instaladas
// ============================================================

// Convierte "Cámara Pro" en "camara-pro" (sin acentos, minúsculas)
private fun slugOf(label: String): String {
    val n = Normalizer.normalize(label, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
    return n.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
}

private fun normOf(s: String): String = slugOf(s).replace("-", "")

private fun levenshtein(a: String, b: String): Int {
    val dp = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        var prev = dp[0]
        dp[0] = i
        for (j in 1..b.length) {
            val tmp = dp[j]
            dp[j] = minOf(
                dp[j] + 1,
                dp[j - 1] + 1,
                prev + (if (a[i - 1] == b[j - 1]) 0 else 1)
            )
            prev = tmp
        }
    }
    return dp[b.length]
}

// Una app instalada
class InstalledApp(val label: String, val packageName: String) {
    val slug: String = slugOf(label).ifEmpty { slugOf(packageName) }
    val norm: String = slug.replace("-", "")
}

// Lista de apps instaladas (se carga la primera vez que se necesita)
class InstalledApps(private val context: Context) {

    private var cache: List<InstalledApp>? = null

    fun all(): List<InstalledApp> {
        val cached = cache
        if (cached != null) return cached
        val fresh = load()
        cache = fresh
        return fresh
    }

    private fun load(): List<InstalledApp> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val seen = LinkedHashMap<String, InstalledApp>()
        for (ri in pm.queryIntentActivities(intent, 0)) {
            val pkg = ri.activityInfo.packageName
            if (pkg == context.packageName || seen.containsKey(pkg)) continue
            seen[pkg] = InstalledApp(ri.loadLabel(pm).toString(), pkg)
        }
        return seen.values.sortedBy { it.slug }
    }

    fun launch(app: InstalledApp): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(app.packageName)
            ?: return false
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return true
    }
}

// Búsqueda y sugerencias
object AppSearch {

    // Devuelve las apps que coinciden y si la coincidencia fue exacta
    fun find(apps: List<InstalledApp>, query: String): Pair<List<InstalledApp>, Boolean> {
        val q = normOf(query)
        if (q.isEmpty()) return Pair(emptyList(), false)

        val exact = apps.filter {
            it.norm == q || it.packageName.equals(query.trim(), ignoreCase = true)
        }
        if (exact.isNotEmpty()) return Pair(exact, true)

        val starts = apps.filter { it.norm.startsWith(q) }
        if (starts.isNotEmpty()) return Pair(starts, false)

        val contains = apps.filter { it.norm.contains(q) }
        if (contains.isNotEmpty()) return Pair(contains, false)

        if (q.length >= 3) {
            val byPackage = apps.filter { normOf(it.packageName).contains(q) }
            if (byPackage.isNotEmpty()) return Pair(byPackage, false)
        }
        return Pair(emptyList(), false)
    }

    // Nombres parecidos al que escribió (corrige errores de tecleo)
    fun suggest(apps: List<InstalledApp>, query: String): List<String> {
        val q = normOf(query)
        if (q.isEmpty()) return emptyList()
        val limit = maxOf(2, q.length / 3)
        return apps
            .mapNotNull { a ->
                val d = minOf(
                    levenshtein(q, a.norm),
                    levenshtein(q, a.norm.take(q.length))
                )
                if (d <= limit) Pair(d, a) else null
            }
            .sortedWith(compareBy({ it.first }, { it.second.slug.length }))
            .map { it.second.slug }
            .distinct()
            .take(3)
    }
}

// Registro del comando en la terminal
object AppCommands {

    fun register(registry: CommandRegistry, apps: InstalledApps) {
        registry.register(
            SimpleCommand("run", "Open an installed app", "run <application>", "Apps") { a, s ->
                run(a, s, apps)
            }
        )
    }

    private fun run(args: List<String>, s: TerminalSession, apps: InstalledApps) {
        val query = args.joinToString(" ").trim()
        if (query.isEmpty()) {
            s.out("Usage: run <application>")
            s.out("Examples:", TermColor.ACCENT)
            s.out("  run chrome")
            s.out("  run whatsapp")
            s.out("  run telegram")
            s.out("  run chatgpt")
            return
        }

        val list = apps.all()
        val (matches, exact) = AppSearch.find(list, query)
        when {
            matches.isEmpty() -> notFound(query, list, s)
            exact || matches.size == 1 -> open(matches[0], s, apps)
            else -> ambiguous(query, matches, s)
        }
    }

    private fun open(app: InstalledApp, s: TerminalSession, apps: InstalledApps) {
        s.out("Opening ${app.label}...", TermColor.ACCENT)
        if (!apps.launch(app)) {
            s.out("Cannot open ${app.label}.", TermColor.ERROR)
        }
    }

    private fun ambiguous(query: String, matches: List<InstalledApp>, s: TerminalSession) {
        s.out("Multiple applications match '$query':")
        matches.take(8).forEach { s.out("  " + it.slug, TermColor.ACCENT) }
        if (matches.size > 8) s.out("  ... and ${matches.size - 8} more", TermColor.DIM)
        s.out("Type the full name, for example: run ${matches[0].slug}", TermColor.DIM)
    }

    private fun notFound(query: String, list: List<InstalledApp>, s: TerminalSession) {
        s.out("Application not found.", TermColor.ERROR)
        val suggestions = AppSearch.suggest(list, query)
        if (suggestions.isNotEmpty()) {
            s.out()
            s.out("Did you mean:")
            suggestions.forEach { s.out(it, TermColor.ACCENT) }
        }
    }
}