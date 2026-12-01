package app.orchard.tv.system

import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.provider.Settings
import java.io.File

/**
 * Tianci / Coocaa firmwares name their own launcher in two places: DEFAULT_HOMEPAGE in
 * /system/pcfg/<model>/config/general_config.xml (read-only, world-readable), and
 * persist.service.homepage.pkg/.cls, which com.tianci.system starts by component on the Home key.
 * Aerial only reads them. PR #992 also had Aerial write those properties to itself while it is
 * Home; that part was not merged: uninstalled without tools/restore.sh first, Skyworth 8R734_A7HP
 * then had no Home at all until a reboot (the PR author's test, 2026-11-03).
 */
object CoocaaHome {
    const val SAVED_HOMEPAGE = "aerial_coocaa_homepage"
    const val SAVED_MODEL = "aerial_coocaa_model"

    // The physical Home key on 85A5F Mini can start this screen even when Android resolves
    // HOME to HaloTV (#78). Other screens of the same package can be opened deliberately.
    fun officeHomepage(context: Context): ComponentName? {
        val home = ComponentName("com.skyworth.officehomepage", "com.skyworth.officehomepage.view.HomepageActivity")
        val info = runCatching { context.packageManager.getActivityInfo(home, 0) }.getOrNull() ?: return null
        val firmwareFlags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
        return home.takeIf { info.isEnabled && info.applicationInfo.flags and firmwareFlags != 0 }
    }

    /**
     * The firmware's own launcher, or null where there is none Aerial can name: DEFAULT_HOMEPAGE
     * first, then persist.service.homepage.*; each only when the activity exists and is not Aerial.
     * On Skyworth 8R734_A7HP (Android 13) it is
     * com.tianci.movieplatform/com.coocaa.aigc.home.home.rootpage.HomeActivity, which declares no
     * Home category at all. Not the properties first: at boot SkyBootIntent "resets" homepage.*
     * to the literal strings home[0] / home[1] before something puts the real value back.
     */
    fun launcher(context: Context): ComponentName? {
        val saved = runCatching { Settings.Global.getString(context.contentResolver, SAVED_HOMEPAGE) }.getOrNull()
        val named = "${property("persist.service.homepage.pkg").orEmpty()}/${property("persist.service.homepage.cls").orEmpty()}"
        return sequenceOf(defaultHomepage(), saved, named)
            .mapNotNull { it?.let(ComponentName::unflattenFromString) }
            .firstOrNull { isLauncher(context, it) }
    }

    /**
     * The home screen of the mode Tianci is in, named by persist.service.model.cls in the package of
     * persist.service.homepage.pkg: with the elder mode on, Skyworth 8R40_G20 (RTD2852, Android 8)
     * had com.ccos.cooui.movieplatform.ElderMainActivity there, and Home opened that one, not
     * homepage.cls (issue #1626, the reporter's getprop). Null where the properties name nothing
     * real, as at boot, when SkyBootIntent resets them for a moment.
     */
    fun modeScreen(context: Context): ComponentName? {
        val pkg = property("persist.service.homepage.pkg").orEmpty()
        val cls = property("persist.service.model.cls").orEmpty()
        if (pkg.isEmpty() || !cls.contains('.')) return null
        return ComponentName(pkg, cls).takeIf { isLauncher(context, it) }
    }

    /** Whether [component] is an activity on this TV, and not Aerial: worth opening. */
    fun isLauncher(context: Context, component: ComponentName): Boolean =
        component.packageName.isNotEmpty() && component.className.isNotEmpty() &&
            component.packageName != context.packageName &&
            runCatching { context.packageManager.getActivityInfo(component, 0) }.isSuccess

    /**
     * Whether a property's value ("pkg/cls") is worth keeping for restore. It is not looked up:
     * the launcher a Coocaa set names may answer no PackageManager query at all, and skipping the
     * save left tools/restore.sh nothing to put back. Empty halves, Aerial itself and the literal
     * home[0] / home[1] SkyBootIntent writes at a boot are not kept; a real activity is not required.
     */
    fun worthKeeping(context: Context, value: String): Boolean {
        val component = runCatching { ComponentName.unflattenFromString(value) }.getOrNull() ?: return false
        if (component.packageName.isEmpty() || component.className.isEmpty()) return false
        if (component.packageName == context.packageName) return false
        if (component.packageName.startsWith(PLACEHOLDER) || component.className.startsWith(PLACEHOLDER)) return false
        return true
    }

    /** The front of the placeholder SkyBootIntent leaves in homepage.* for some seconds at a boot. */
    private const val PLACEHOLDER = "home["

    /** DEFAULT_HOMEPAGE, found the way SkyBootIntent.initPcfgPath finds the file. */
    private fun defaultHomepage(): String? = runCatching {
        val model = property("ro.build.skymodel").orEmpty()
        val type = property("ro.build.skytype").orEmpty()
        if (model.isEmpty() || type.isEmpty()) return null
        val base = File("/system/pcfg/${model}_$type")
        val panel = property("persist.sys.panel_size").orEmpty()
        val param = property("third.get.panel.param").orEmpty()
        val dirs = buildList {
            if (panel.isNotEmpty()) {
                if (param.isNotEmpty()) add(File(base, "${panel}_$param"))
                add(File(base, panel))
            }
            add(base)
        }
        val file = dirs.map { File(it, "config/general_config.xml") }.firstOrNull { it.canRead() } ?: return null
        Regex("""name="DEFAULT_HOMEPAGE"\s+value="([^"]+)"""").find(file.readText())?.groupValues?.get(1)
    }.getOrNull()

    private fun property(key: String): String? = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, key) as String
    }.getOrNull()
}
