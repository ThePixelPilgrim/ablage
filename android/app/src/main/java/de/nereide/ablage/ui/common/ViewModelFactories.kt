package de.nereide.ablage.ui.common

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import de.nereide.ablage.AblageApp
import de.nereide.ablage.AppContainer

/** Resolves the [Application] from any [CreationExtras] used by a ViewModel factory. */
fun CreationExtras.application(): Application =
    this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as Application

/** Resolves the app's [AppContainer] from any [CreationExtras] used by a ViewModel factory. */
fun CreationExtras.appContainer(): AppContainer = (application() as AblageApp).container
