package com.randall.ubuntulauncher

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ============================================================
//  Arquitectura de comandos de la terminal
//  Para agregar un comando nuevo: registre un SimpleCommand en
//  BasicCommands.registerAll (o en otro objeto parecido).
// ============================================================

// Colores lógicos de la salida; la pantalla decide el color real
enum class TermColor { TEXT, ACCENT, ERROR, DIM }

// Lo que la pantalla de la terminal debe saber hacer
interface TerminalOutput {
    fun write(text: String, color: TermColor)
    fun clearScreen()
    fun closeTerminal()
}

// La "forma" de cualquier comando
interface TerminalCommand {
    val name: String
    val description: String
    val usage: String
    val category: String
    fun run(args: List<String>, session: TerminalSession)
}

// Comando sencillo definido con una función
class SimpleCommand(
    override val name: String,
    override val description: String,
    override val usage: String = name,
    override val category: String = "General",
    private val body: (List<String>, TerminalSession) -> Unit
) : TerminalCommand {
    override fun run(args: List<String>, session: TerminalSession) = body(args, session)
}

// Lista de comandos disponibles
class CommandRegistry {
    private val commands = LinkedHashMap<String, TerminalCommand>()

    fun register(command: TerminalCommand) {
        commands[command.name.lowercase()] = command
    }

    fun find(name: String): TerminalCommand? = commands[name.lowercase()]

    fun names(): List<String> = commands.keys.toList()

    // Comandos agrupados por categoría (en el orden en que se registraron)
    fun byCategory(): Map<String, List<TerminalCommand>> {
        val result = LinkedHashMap<String, List<TerminalCommand>>()
        for (cat in commands.values.map { it.category }.distinct()) {
            result[cat] = commands.values.filter { it.category == cat }.sortedBy { it.name }
        }
        return result
    }
}

// ============================================================
//  Sistema de archivos simulado
// ============================================================

class FsEntry(val name: String, val isDir: Boolean)

object VirtualFs {
    const val HOME = "/home/user"

    private fun dir(name: String) = FsEntry(name, true)
    private fun file(name: String) = FsEntry(name, false)

    // Contenido de cada carpeta. Una carpeta que no aparece aquí está vacía.
    private val tree: Map<String, List<FsEntry>> = mapOf(
        "/" to listOf(dir("bin"), dir("etc"), dir("home"), dir("opt"), dir("tmp"), dir("usr"), dir("var")),
        "/home" to listOf(dir("user")),
        "/home/user" to listOf(
            dir("Desktop"), dir("Documents"), dir("Downloads"),
            dir("Music"), dir("Pictures"), dir("Videos"),
            file("welcome.txt")
        )
    )

    private fun parentOf(path: String): String {
        val p = path.substringBeforeLast('/', "")
        return if (p.isEmpty()) "/" else p
    }

    fun nameOf(path: String): String = path.substringAfterLast('/')

    private fun entryOf(path: String): FsEntry? {
        if (path == "/") return null
        val siblings = tree[parentOf(path)] ?: emptyList()
        return siblings.firstOrNull { it.name == nameOf(path) }
    }

    fun exists(path: String): Boolean = path == "/" || entryOf(path) != null

    fun isDir(path: String): Boolean = path == "/" || entryOf(path)?.isDir == true

    fun list(path: String): List<FsEntry> = tree[path] ?: emptyList()

    // Convierte lo que escribió el usuario en una ruta absoluta (maneja ~, . y ..)
    fun resolve(cwd: String, arg: String): String {
        val raw = when {
            arg.isEmpty() || arg == "~" -> HOME
            arg.startsWith("~/") -> "$HOME/" + arg.substring(2)
            arg.startsWith("/") -> arg
            else -> (if (cwd == "/") "" else cwd) + "/" + arg
        }
        val stack = ArrayList<String>()
        for (seg in raw.split("/")) {
            when (seg) {
                "", "." -> {}
                ".." -> {
                    if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
                }
                else -> {
                    stack.add(seg)
                }
            }
        }
        return "/" + stack.joinToString("/")
    }
}

// ============================================================
//  Sesión: historial, carpeta actual y ejecución de líneas
// ============================================================

class TerminalSession(private val output: TerminalOutput) {

    val registry = CommandRegistry()
    val history = mutableListOf<String>()
    var cwd: String = VirtualFs.HOME

    // Gancho para el futuro: se llama cuando el comando no existe.
    // Debe devolver true si ya lo resolvió (por ejemplo, abrir una app).
    var fallback: ((String) -> Boolean)? = null

    init {
        BasicCommands.registerAll(registry)
    }

    fun write(text: String, color: TermColor = TermColor.TEXT) = output.write(text, color)

    fun out(text: String = "", color: TermColor = TermColor.TEXT) = output.write(text + "\n", color)

    fun clearScreen() = output.clearScreen()

    fun exit() = output.closeTerminal()

    fun promptPath(): String = when {
        cwd == VirtualFs.HOME -> "~"
        cwd.startsWith(VirtualFs.HOME + "/") -> "~" + cwd.removePrefix(VirtualFs.HOME)
        else -> cwd
    }

    fun prompt(): String = "user@android:" + promptPath() + "$ "

    fun execute(rawLine: String) {
        val line = rawLine.trim()
        if (line.isEmpty()) return
        history.add(line)
        val tokens = tokenize(line)
        if (tokens.isEmpty()) return
        val name = tokens[0].lowercase()
        val args = tokens.drop(1)
        val command = registry.find(name)
        if (command != null) {
            try {
                command.run(args, this)
            } catch (e: Exception) {
                out("$name: error: ${e.message}", TermColor.ERROR)
            }
        } else if (fallback?.invoke(line) != true) {
            out("Command not found: $name", TermColor.ERROR)
            out("Type \"commands\" to view available commands.")
        }
    }

    // Separa la línea en palabras; respeta comillas
    private fun tokenize(line: String): List<String> {
        val tokens = ArrayList<String>()
        val current = StringBuilder()
        var quote: Char? = null
        var started = false
        for (ch in line) {
            if (quote != null) {
                if (ch == quote) {
                    quote = null
                } else {
                    current.append(ch)
                }
            } else if (ch == '"' || ch == '\'') {
                quote = ch
                started = true
            } else if (ch.isWhitespace()) {
                if (current.isNotEmpty() || started) {
                    tokens.add(current.toString())
                    current.setLength(0)
                    started = false
                }
            } else {
                current.append(ch)
            }
        }
        if (current.isNotEmpty() || started) tokens.add(current.toString())
        return tokens
    }
}

// ============================================================
//  Comandos básicos
// ============================================================

object BasicCommands {

    fun registerAll(r: CommandRegistry) {
        // Terminal
        r.register(SimpleCommand("help", "Show general help", "help [command]", "Terminal") { a, s -> help(a, s) })
        r.register(SimpleCommand("commands", "List all commands", "commands", "Terminal") { _, s -> commands(s) })
        r.register(SimpleCommand("exit", "Close the terminal", "exit", "Terminal") { _, s -> s.exit() })

        // Linux
        r.register(SimpleCommand("clear", "Clear the screen", "clear", "Linux") { _, s -> s.clearScreen() })
        r.register(SimpleCommand("ls", "List directory contents", "ls [-l] [directory]", "Linux") { a, s -> ls(a, s) })
        r.register(SimpleCommand("cd", "Change the directory", "cd [directory]", "Linux") { a, s -> cd(a, s) })
        r.register(SimpleCommand("pwd", "Print working directory", "pwd", "Linux") { _, s -> s.out(s.cwd) })
        r.register(SimpleCommand("date", "Show date and time", "date", "Linux") { _, s -> date(s) })
        r.register(SimpleCommand("whoami", "Show the user name", "whoami", "Linux") { _, s -> s.out("user") })
        r.register(SimpleCommand("history", "Show command history", "history [-c]", "Linux") { a, s -> history(a, s) })
        r.register(SimpleCommand("echo", "Print text", "echo <text>", "Linux") { a, s -> s.out(a.joinToString(" ")) })
    }

    private fun help(args: List<String>, s: TerminalSession) {
        if (args.isNotEmpty()) {
            val c = s.registry.find(args[0])
            if (c == null) {
                s.out("help: no help for '${args[0]}'", TermColor.ERROR)
                return
            }
            s.out(c.name, TermColor.ACCENT)
            s.out("  " + c.description)
            s.out("  Usage: " + c.usage)
            return
        }
        s.out("Ubuntu Launcher Terminal - help", TermColor.ACCENT)
        s.out()
        s.out("Type a command and press Enter.")
        s.out("Type \"commands\" to view available commands.")
        s.out("Type \"help <command>\" for help about one command.")
        s.out("Use the arrow buttons to browse the history.")
    }

    private fun commands(s: TerminalSession) {
        s.out("Available commands:", TermColor.ACCENT)
        for ((category, list) in s.registry.byCategory()) {
            s.out()
            s.out("$category:", TermColor.ACCENT)
            list.forEach { s.out("  " + it.name.padEnd(10) + it.description) }
        }
    }

    private fun ls(args: List<String>, s: TerminalSession) {
        var long = false
        val paths = ArrayList<String>()
        for (a in args) {
            if (a.startsWith("-") && a.length > 1) {
                if (a.contains('l')) long = true
            } else {
                paths.add(a)
            }
        }
        val shown = paths.firstOrNull() ?: "."
        val target = if (paths.isEmpty()) s.cwd else VirtualFs.resolve(s.cwd, paths[0])
        if (!VirtualFs.exists(target)) {
            s.out("ls: cannot access '$shown': No such file or directory", TermColor.ERROR)
            return
        }
        if (!VirtualFs.isDir(target)) {
            s.out(VirtualFs.nameOf(target))
            return
        }
        val entries = VirtualFs.list(target)
        if (long) {
            for (e in entries) {
                val perm = if (e.isDir) "drwxr-xr-x" else "-rw-r--r--"
                s.write("$perm user user  ", TermColor.DIM)
                s.out(e.name, if (e.isDir) TermColor.ACCENT else TermColor.TEXT)
            }
        } else {
            var width = 0
            for (e in entries) {
                val cell = e.name + "  "
                if (width + cell.length > 40) {
                    s.out()
                    width = 0
                }
                s.write(cell, if (e.isDir) TermColor.ACCENT else TermColor.TEXT)
                width += cell.length
            }
            if (width > 0) s.out()
        }
    }

    private fun cd(args: List<String>, s: TerminalSession) {
        val arg = args.firstOrNull() ?: "~"
        val target = VirtualFs.resolve(s.cwd, arg)
        when {
            !VirtualFs.exists(target) -> s.out("cd: $arg: No such file or directory", TermColor.ERROR)
            !VirtualFs.isDir(target) -> s.out("cd: $arg: Not a directory", TermColor.ERROR)
            else -> {
                s.cwd = target
            }
        }
    }

    private fun date(s: TerminalSession) {
        s.out(SimpleDateFormat("EEE MMM d HH:mm:ss zzz yyyy", Locale.US).format(Date()))
    }

    private fun history(args: List<String>, s: TerminalSession) {
        if (args.firstOrNull() == "-c") {
            s.history.clear()
            return
        }
        s.history.forEachIndexed { i, h ->
            s.out(String.format(Locale.US, "%4d  %s", i + 1, h))
        }
    }
}