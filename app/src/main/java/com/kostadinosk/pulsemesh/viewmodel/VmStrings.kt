// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.util.AppStrings

/** A status line or message for the person holding this phone, in the app's language. Never for data or other phones. */
internal fun MeshViewModel.say(en: String, el: String): String = AppStrings.tr(_uiState.value.appLanguage, en, el)
