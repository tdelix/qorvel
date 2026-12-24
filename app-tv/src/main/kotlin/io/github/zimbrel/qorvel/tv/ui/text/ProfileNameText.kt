package io.github.zimbrel.qorvel.tv.ui.text

import androidx.compose.runtime.Composable
import io.github.zimbrel.qorvel.core.profile.DEFAULT_PROFILE_NAME
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.profile_default_name
import org.jetbrains.compose.resources.stringResource

/**
 * The name a screen shows for a stored profile name: the default profile is stored under a key,
 * since profiles sync between devices in different languages, and shown under its translated name.
 */
@Composable
internal fun profileDisplayName(storedName: String): String =
    if (storedName == DEFAULT_PROFILE_NAME) stringResource(Res.string.profile_default_name) else storedName
