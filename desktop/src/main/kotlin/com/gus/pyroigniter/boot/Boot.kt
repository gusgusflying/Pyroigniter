package com.gus.pyroigniter.boot

import java.io.File
import java.net.URL
import java.net.URLClassLoader
import java.util.Enumeration
import java.util.Properties

/**
 * The app's real entry point. It never touches the app's own classes directly, so an
 * installed update can replace them all:
 *  - Updates live in ~/.local/share/pyroigniter-tools/app-updates (current.properties points at
 *    app-<version>.jar). They are small jars of the app's own classes + resources only; the
 *    libraries (Compose, Java runtime…) come from the installed app.
 *  - An update is used only if it is NEWER than the installed app and built against the SAME
 *    libraries ("deps" fingerprint). Otherwise the installed app runs as-is.
 *  - Crash guard: "starting" is written before launching an update and removed by the app once its
 *    window is up. If the previous launch of that version never got that far, it's marked failed and
 *    the installed app runs instead.
 *  - PYRO_NO_UPDATE=1 always runs the installed app.
 */
object Boot {
    const val MAIN = "com.gus.pyroigniter.desktop.MainKt"
    private var picked: String? = null

    @JvmStatic fun updatesDir(): File {
        val xdg = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }?.let(::File) ?: File(System.getProperty("user.home"), ".local/share")
        return File(xdg, "pyroigniter-tools/app-updates")
    }

    /** version + deps of the installed app (read from the launcher's own class path). */
    @JvmStatic fun builtIn(): Properties = Properties().apply {
        Boot::class.java.classLoader.getResourceAsStream("app.properties")?.use { load(it) }
    }

    @JvmStatic fun newer(a: String?, b: String?): Boolean {
        val x = a?.split('.')?.map { it.toIntOrNull() ?: 0 } ?: return false
        val y = b?.split('.')?.map { it.toIntOrNull() ?: 0 } ?: return true
        for (i in 0 until maxOf(x.size, y.size)) { val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }; if (d != 0) return d > 0 }
        return false
    }

    /** The update jar to run, or null for the installed app. */
    @JvmStatic fun pick(): File? {
        if (System.getenv("PYRO_NO_UPDATE") == "1") return null
        val dir = updatesDir()
        val cur = File(dir, "current.properties").takeIf { it.exists() } ?: return null
        val p = Properties().apply { cur.inputStream().use { load(it) } }
        val ver = p.getProperty("version") ?: return null
        val jar = File(dir, p.getProperty("jar", "")).takeIf { it.isFile } ?: return null
        val base = builtIn()
        if (!newer(ver, base.getProperty("version"))) return null                 // installed app is as new or newer
        if (p.getProperty("deps") != base.getProperty("deps")) return null        // built for other libraries
        if (File(dir, "failed-$ver").exists()) return null
        val starting = File(dir, "starting")
        if (starting.exists() && starting.readText().trim() == ver) {             // last start of this version never got its window up
            File(dir, "failed-$ver").writeText("didn't start\n"); starting.delete(); return null
        }
        starting.writeText(ver)
        picked = ver
        return jar
    }

    @JvmStatic fun main(args: Array<String>) {
        val jar = runCatching { pick() }.getOrNull()
        val loader: ClassLoader = if (jar != null) {
            System.setProperty("pyro.update.jar", jar.path)
            AppFirstLoader(arrayOf(jar.toURI().toURL()), Boot::class.java.classLoader)
        } else Boot::class.java.classLoader
        Thread.currentThread().contextClassLoader = loader
        val main = try { loader.loadClass(MAIN) } catch (e: Throwable) {
            if (jar == null) throw e
            File(updatesDir(), "starting").delete()
            File(updatesDir(), "failed-$picked").writeText(e.toString())
            System.clearProperty("pyro.update.jar")
            Thread.currentThread().contextClassLoader = Boot::class.java.classLoader
            Boot::class.java.classLoader.loadClass(MAIN)
        }
        main.getMethod("main", Array<String>::class.java).invoke(null, args)
    }
}

/** The app's own classes and resources come from the update jar first; everything else from the installed app. */
class AppFirstLoader(urls: Array<URL>, parent: ClassLoader) : URLClassLoader(urls, parent) {
    private fun ours(name: String) = name.startsWith("com.gus.pyroigniter.") && !name.startsWith("com.gus.pyroigniter.boot.")

    override fun loadClass(name: String, resolve: Boolean): Class<*> = synchronized(getClassLoadingLock(name)) {
        if (!ours(name)) return super.loadClass(name, resolve)
        val c = findLoadedClass(name) ?: try { findClass(name) } catch (_: ClassNotFoundException) { parent.loadClass(name) }
        if (resolve) resolveClass(c)
        c
    }

    override fun getResource(name: String): URL? = findResource(name) ?: parent.getResource(name)

    override fun getResources(name: String): Enumeration<URL> {
        val all = findResources(name).toList() + parent.getResources(name).toList()
        return java.util.Collections.enumeration(all)
    }

    companion object { init { registerAsParallelCapable() } }
}
