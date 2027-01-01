package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.runtime.Composable
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.settings_section_people
import io.github.zimbrel.qorvel.resources.settings_title
import io.github.zimbrel.qorvel.resources.settings_vault
import io.github.zimbrel.qorvel.resources.source_has_vault
import io.github.zimbrel.qorvel.resources.sources_title
import io.github.zimbrel.qorvel.resources.twins_keep_both
import io.github.zimbrel.qorvel.resources.twins_merge
import io.github.zimbrel.qorvel.resources.twins_title
import io.github.zimbrel.qorvel.resources.vault_add_by_code
import io.github.zimbrel.qorvel.resources.vault_add_by_qr
import io.github.zimbrel.qorvel.resources.vault_add_start
import io.github.zimbrel.qorvel.resources.vault_code_yes
import io.github.zimbrel.qorvel.resources.vault_guide_add
import io.github.zimbrel.qorvel.resources.vault_guide_after
import io.github.zimbrel.qorvel.resources.vault_guide_aim
import io.github.zimbrel.qorvel.resources.vault_guide_each
import io.github.zimbrel.qorvel.resources.vault_guide_join
import io.github.zimbrel.qorvel.resources.vault_guide_make
import io.github.zimbrel.qorvel.resources.vault_guide_make_copied
import io.github.zimbrel.qorvel.resources.vault_guide_on_both
import io.github.zimbrel.qorvel.resources.vault_guide_on_first
import io.github.zimbrel.qorvel.resources.vault_guide_on_member
import io.github.zimbrel.qorvel.resources.vault_guide_on_new
import io.github.zimbrel.qorvel.resources.vault_guide_on_new_tv
import io.github.zimbrel.qorvel.resources.vault_guide_on_phone
import io.github.zimbrel.qorvel.resources.vault_guide_on_same
import io.github.zimbrel.qorvel.resources.vault_guide_on_twins
import io.github.zimbrel.qorvel.resources.vault_guide_once
import io.github.zimbrel.qorvel.resources.vault_guide_phone
import io.github.zimbrel.qorvel.resources.vault_guide_same
import io.github.zimbrel.qorvel.resources.vault_guide_show
import io.github.zimbrel.qorvel.resources.vault_guide_site
import io.github.zimbrel.qorvel.resources.vault_guide_site_about
import io.github.zimbrel.qorvel.resources.vault_guide_site_typed
import io.github.zimbrel.qorvel.resources.vault_guide_storage
import io.github.zimbrel.qorvel.resources.vault_guide_twins
import io.github.zimbrel.qorvel.resources.vault_guide_type
import io.github.zimbrel.qorvel.resources.vault_new_start
import io.github.zimbrel.qorvel.resources.vault_scan_start
import io.github.zimbrel.qorvel.resources.vault_shown_other
import io.github.zimbrel.qorvel.resources.vault_storage_by_code
import io.github.zimbrel.qorvel.resources.vault_storage_connect
import io.github.zimbrel.qorvel.resources.vault_storage_join
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * One thing to do to link the devices of a household: [what], where each of the [buttons] has the very name it shows.
 *
 * @param number its place in its part, null where the order does not matter.
 * @param where the device it is done on, null where [what] says it.
 * @param whatIfCopied what takes the place of [what] where the words of a vault can be copied.
 * @param takesAddress whether the address of the storage is copied there.
 */
class LinkStep(val number: Int?, val where: StringResource?, val what: StringResource, vararg val buttons: StringResource, val whatIfCopied: StringResource = what, val takesAddress: Boolean = false)

/** The steps that link the devices of a household, under the [title] that says how often they are done. */
enum class LinkPart(val title: StringResource, vararg val steps: LinkStep) {
    ONCE(
        Res.string.vault_guide_once,
        LinkStep(
            1, Res.string.vault_guide_on_first, Res.string.vault_guide_make,
            Res.string.settings_title, Res.string.settings_section_people, Res.string.settings_vault, Res.string.vault_new_start, whatIfCopied = Res.string.vault_guide_make_copied,
        ),
        LinkStep(2, Res.string.vault_guide_on_same, Res.string.vault_guide_storage, Res.string.vault_storage_connect),
    ),
    /** Nothing is typed. */
    PHONE(
        Res.string.vault_guide_phone,
        LinkStep(
            1, Res.string.vault_guide_on_new_tv, Res.string.vault_guide_show,
            Res.string.settings_title, Res.string.settings_section_people, Res.string.settings_vault, Res.string.source_has_vault, Res.string.vault_storage_join,
        ),
        LinkStep(2, Res.string.vault_guide_on_phone, Res.string.vault_guide_aim, Res.string.settings_vault, Res.string.vault_add_start, Res.string.vault_scan_start),
        LinkStep(3, Res.string.vault_guide_on_both, Res.string.vault_guide_same, Res.string.vault_code_yes),
    ),
    CODE(
        Res.string.vault_guide_each,
        LinkStep(
            1, Res.string.vault_guide_on_new, Res.string.vault_guide_join,
            Res.string.settings_title, Res.string.settings_section_people, Res.string.settings_vault, Res.string.source_has_vault, Res.string.vault_storage_join, Res.string.vault_storage_by_code,
            Res.string.vault_shown_other, takesAddress = true,
        ),
        LinkStep(2, Res.string.vault_guide_on_member, Res.string.vault_guide_add, Res.string.settings_vault, Res.string.vault_add_start, Res.string.vault_add_by_code),
        LinkStep(3, Res.string.vault_guide_on_new, Res.string.vault_guide_type),
        LinkStep(4, Res.string.vault_guide_on_both, Res.string.vault_guide_same, Res.string.vault_code_yes),
    ),
    SITE(
        Res.string.vault_guide_site,
        LinkStep(null, null, Res.string.vault_guide_site_about, Res.string.settings_vault, Res.string.vault_add_start, Res.string.vault_add_by_qr),
        LinkStep(null, null, Res.string.vault_guide_site_typed, Res.string.vault_add_by_code),
    ),
    AFTER(
        Res.string.vault_guide_after,
        LinkStep(
            null, Res.string.vault_guide_on_twins, Res.string.vault_guide_twins,
            Res.string.settings_title, Res.string.settings_section_people, Res.string.sources_title, Res.string.twins_title, Res.string.twins_merge, Res.string.twins_keep_both,
        ),
    ),
}

/** [mayCopy] tells whether the words of a vault can be copied on this device. */
@Composable
fun LinkStep.words(mayCopy: Boolean): String = stringResource(if (mayCopy) whatIfCopied else what, *buttons.map { stringResource(it) }.toTypedArray())

/** The device it is done on, after its number when it has one. */
@Composable
fun LinkStep.place(): String? = where?.let { stringResource(it) }?.let { if (number == null) it else "$number. $it" }
