package eu.kanade.tachiyomi.ui.extension.details

import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.ui.base.presenter.BaseCoroutinePresenter
import eu.kanade.tachiyomi.util.system.launchUI
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class ExtensionDetailsPresenter(
    val pkgName: String,
    private val extensionManager: ExtensionManager = Injekt.get(),
) : BaseCoroutinePresenter<ExtensionDetailsController>() {

    val extension = extensionManager.getInstalledExtensions().find { it.pkgName == pkgName }

    override fun onCreate() {
        super.onCreate()
        bindToUninstalledExtension()
    }

    private fun bindToUninstalledExtension() {
        extensionManager.installedExtensionsFlow
            .drop(1)
            .onEach { extensions ->
                // An update replaces the sources shown here, so it closes this too
                if (extensions.none { it.pkgName == pkgName && it.versionCode == extension?.versionCode }) {
                    presenterScope.launchUI { view?.onExtensionUninstalled() }
                }
            }
            .launchIn(presenterScope)
    }

    fun uninstallExtension() {
        val extension = extension ?: return
        extensionManager.uninstallExtension(extension.pkgName)
    }
}
