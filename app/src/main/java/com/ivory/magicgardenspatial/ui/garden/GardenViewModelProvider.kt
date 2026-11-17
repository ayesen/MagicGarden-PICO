package com.ivory.magicgardenspatial.ui.garden

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.findViewTreeViewModelStoreOwner

/** Template-compatible lifecycle adapter; lifecycle-viewmodel-compose is not a compile dependency. */
@Composable
internal fun viewModel(factory: GardenViewModelFactory): GardenViewModel {
    val view = LocalView.current
    val owner = checkNotNull(view.findViewTreeViewModelStoreOwner()) { "Missing spatial activity ViewModel owner" }
    return remember(owner, factory) { ViewModelProvider(owner, factory).get("garden:"+factory.directory.canonicalPath,GardenViewModel::class.java) }
}
