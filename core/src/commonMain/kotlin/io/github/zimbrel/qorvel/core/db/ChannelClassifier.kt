package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.classify.AdultDetector
import io.github.zimbrel.qorvel.core.classify.ChannelDatabase
import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.classify.CountryDetection
import io.github.zimbrel.qorvel.core.classify.CountryDetector
import io.github.zimbrel.qorvel.core.classify.CountryOrigin
import io.github.zimbrel.qorvel.core.classify.DatabaseClassifier
import io.github.zimbrel.qorvel.core.classify.DetectedPlace
import io.github.zimbrel.qorvel.core.classify.GeneralistNames
import io.github.zimbrel.qorvel.core.classify.NearTheme
import io.github.zimbrel.qorvel.core.classify.Nearness
import io.github.zimbrel.qorvel.core.classify.RadioNames
import io.github.zimbrel.qorvel.core.classify.ShownNames
import io.github.zimbrel.qorvel.core.classify.ThemeBundles
import io.github.zimbrel.qorvel.core.classify.ThemeDetection
import io.github.zimbrel.qorvel.core.classify.ThemeDetector
import io.github.zimbrel.qorvel.core.classify.ThemeDictionary
import io.github.zimbrel.qorvel.core.classify.ThemeOrigin
import io.github.zimbrel.qorvel.core.classify.TitleCase
import io.github.zimbrel.qorvel.core.epg.VariantFacts
import io.github.zimbrel.qorvel.core.epg.VariantNames
import io.github.zimbrel.qorvel.core.refresh.SeparatorLines
import io.github.zimbrel.qorvel.core.sources.m3u.M3uKey
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * Stores with each channel its country, its theme and the name the lists show of it ([ShownNames], in capitals only where one writes them:
 * [TitleCase]), for the lists to read them as they are; and whether its name says it is adult,
 * with the same for each group, which [ChannelStore] does as it writes them: only other words change it here.
 *
 * Whatever makes them stale (an import of the source or of one of its guides, a match that changes) asks for the source
 * in its own transaction (table `classification_due`). [classifyDue] does what was asked, a page of channels at a time,
 * each written with how far it went: stopped anywhere, it goes on from there. Only the channels that change are written.
 *
 * A channel the channel database knows (iptv-org, and the app's own list beside it) takes its country, its theme and its adult
 * flag from there first, but the country a prefix of its name opposes; the database only adds to what makes a channel adult.
 *
 * The theme, by the first hint that tells it: a radio is one, whatever else it is (the provider says so, its name, or the section of
 * radios it is in), then a channel that says it is of a free platform is of that platform; then a region after the name of a channel
 * that has one for each, the app's own list, a section or a group named after a platform, one of regional channels unless the database
 * tells a genre, the list of large general channels, the categories of the database, the database found by a wider search in the
 * country of the channel ([ChannelDatabase.near]), the section the provider put it in, the keywords of its group then of its name, the
 * same name in the database in other countries only, a large general channel of another country, the network its name begins with; once
 * every page is done, the theme its numbered family or its other qualities share, the latter before what other countries or a network
 * tell; then an event slot, the guide, and at last a channel of a catch-up or FAST bundle. A video on demand is one for children by the
 * theme found so, or another one.
 *
 * The programmes of a channel tell its theme when nothing before does: each by its first known category, in the order of the guide,
 * and the theme is that of more than half of them all, or of more than half of those that have a category when enough of them do.
 * The most frequent one is not enough, as a general channel would be a news channel for its few bulletins; programmes of all kinds,
 * none of them most, make it general. A guide without any category may write the genre at the head of its texts.
 *
 * One instance per database: [classifyDue] runs alone.
 *
 * @param channelDatabase the copy of the iptv-org database; read on [ioContext], at the first run, as it is large.
 * @param dictionaries read on [ioContext], at the first run.
 */
class ChannelClassifier(
    private val database: QorvelDatabase,
    private val settings: DeviceSettingStore,
    private val ioContext: CoroutineContext,
    private val channelDatabase: () -> ChannelDatabase = { ChannelDatabase.bundled },
    private val dictionaries: () -> ClassifyDictionaries = { ClassifyDictionaries.bundled },
) {
    private val due = database.classificationDueQueries
    private val channels = database.channelQueries
    private val groups = database.providerGroupQueries
    private val programmes = database.programmeQueries

    private val alone = Mutex()
    private var opened: Detectors? = null

    private class Detectors(dictionaries: ClassifyDictionaries, database: ChannelDatabase) {
        val countries = CountryDetector(dictionaries)
        val generalists = GeneralistNames(dictionaries)
        val database = DatabaseClassifier(dictionaries, database)
        val themes = ThemeDetector(dictionaries)
        val adults = AdultDetector(dictionaries.adult)
        val variants = VariantNames(dictionaries)
        val radios = RadioNames()
        val names = dictionaries.names
        val categories = dictionaries.themes.categories
        val titleCase = TitleCase(database.casing, dictionaries.casing.forms, database::casedName)
    }

    /** Emits at once, then each time channels may be due: [classifyDue] is to be called. */
    fun asked(): Flow<Unit> = due.selectNext().changes()

    /**
     * Classifies the channels of every source that was asked for; to be called again when it was stopped. [betweenPages] runs before
     * each page but the first, for the caller to leave the processor to something else meanwhile.
     */
    suspend fun classifyDue(betweenPages: suspend () -> Unit = {}) = alone.withLock {
        withContext(ioContext) {
            val detectors = opened ?: traced(OPEN_SECTION) { open() }.also { opened = it }
            var run: Run? = null
            while (true) {
                if (run != null) {
                    if (due.selectNext().executeAsOneOrNull() == null) break
                    betweenPages()
                }
                val next = due.selectNext().executeAsOneOrNull() ?: break
                // Both: one request may be for every source.
                val goesOn = run != null && run.sourceId == next.source_id && run.request == next.request
                val current = if (goesOn) run else Run(next.source_id, next.request, detectors)
                current.classify(next.after_key)
                run = current
            }
        }
    }

    /**
     * What was found with other dictionaries, another channel database or other rules is stale, in every source: an update of the
     * app brings them.
     */
    private fun open(): Detectors {
        val words = dictionaries()
        val base = channelDatabase()
        val rules = M3uKey.fnv1a64(
            "$RULES ${words.countries} ${words.regions} ${words.themes} ${words.languages} ${words.adult} ${words.generalists} ${words.casing} ${base.source} ${base.casing.size} ${base.listedChannels}",
        )
        database.transaction {
            if (settings.get(RULES_KEY) != rules) {
                due.askAll(newRecordId())
                settings.put(RULES_KEY, rules)
            }
        }
        return Detectors(words, base)
    }

    /** What [request] asks of [sourceId]. */
    private inner class Run(val sourceId: String, val request: String, private val detectors: Detectors) {
        /** By `epg_channel.id`: the variants of a channel share its guide. */
        private val themes = HashMap<Long, ThemeDetection>()

        /** By their text: a list has few. */
        private val labels = HashMap<String, Label>()

        /** The groups of sections without group whose channels are radios. */
        private val radioSections: Set<String> by lazy { radioSections() }

        /** The page after channel [afterKey]; nothing is written when the source was asked for again meanwhile. */
        suspend fun classify(afterKey: String) {
            val page = traced(READ_SECTION) { channels.selectToClassify(sourceId, afterKey, PAGE).executeAsList() }
            // The same few categories come back all along; kept for a page only, as a guide may write anything there.
            val themeOfCategories = HashMap<String, String?>()
            val changes = traced(DETECT_SECTION) {
                page.mapNotNull { channel ->
                    currentCoroutineContext().ensureActive()
                    channel.classified(themeOfCategories).keepingShared(channel.stored()).takeIf { it != channel.stored() }?.let { channel.key to it }
                }
            }
            val isLast = page.size < PAGE
            val shared = if (isLast) traced(SHARED_SECTION) { shared(changes.toMap()) } else emptyList()
            traced(WRITE_SECTION) { writePage(afterKey, page, changes, shared, isLast) }
        }

        /** The [changes] of [page], which begins after channel [afterKey], and how far it went. */
        private fun writePage(afterKey: String, page: List<SelectToClassify>, changes: List<Pair<String, Classification>>, shared: List<Pair<String, ThemeDetection>>, isLast: Boolean) =
            database.transaction {
                if (due.selectBySource(sourceId).executeAsOneOrNull()?.request != request) return@transaction
                changes.forEach { (key, found) -> write(key, found) }
                shared.forEach { (key, theme) -> channels.updateTheme(theme.theme, theme.origin, sourceId, key) }
                val areGroupsChanged = afterKey.isEmpty() && classifyGroups()
                if (changes.isNotEmpty() || shared.isNotEmpty() || areGroupsChanged) database.outdateLists(sourceId)
                if (isLast) due.deleteBySource(sourceId) else due.advance(page.last().key, sourceId)
            }

        private fun write(key: String, found: Classification) {
            channels.updateFound(
                found.country, found.countryOrigin, found.theme, found.themeOrigin, if (found.isAdult) 1L else 0L,
                found.variant.key, found.variant.rank.toLong(), found.variant.quality, found.shownName, sourceId, key,
            )
        }

        /**
         * A theme the family or the other qualities gave stays as long as nothing before them tells another: [shared] looks at it again,
         * once every page is done.
         */
        private fun Classification.keepingShared(stored: Classification): Classification =
            if (stored.themeOrigin in SHARED && themeOrigin in BELOW_SHARED || stored.themeOrigin == ThemeOrigin.VARIANT && themeOrigin in UNSURE) copy(theme = stored.theme, themeOrigin = stored.themeOrigin) else this

        /**
         * The channels of the source whose theme their numbered family or their other qualities tell, and those whose theme they no longer
         * tell, which take their own again; [written] are those of the last page, not stored yet. One read of the whole source.
         */
        private suspend fun shared(written: Map<String, Classification>): List<Pair<String, ThemeDetection>> {
            val stored = channels.selectThemes(sourceId).executeAsList().map { row ->
                written[row.key]?.let { row.copy(country = it.country, theme = it.theme, theme_origin = it.themeOrigin, variant_key = it.variant.key) } ?: row
            }
            fun List<SelectThemes>.telling() = filter { it.theme != null && it.theme_origin !in SHARED && it.theme_origin !in BELOW_SHARED }
            fun List<SelectThemes>.byQuality() = filter { it.variant_key != null }.groupBy { it.variant_key }
            fun Map<String?, List<SelectThemes>>.others(row: SelectThemes) = row.variant_key?.let { this[it] }?.filter { it.key != row.key }.orEmpty()
            val sure = stored.telling().filter { it.theme_origin !in UNSURE && it.theme_origin !in BUNDLED }.byQuality()
            fun sureOf(row: SelectThemes) = sure.others(row).agreed()?.let { ThemeDetection(it, ThemeOrigin.VARIANT) }
            // What a channel has from its other qualities may hide a theme of its own, unsure, that only they come before: it is put back
            // first, so that the others are told by the same themes every time.
            val all = stored.map { row ->
                currentCoroutineContext().ensureActive()
                val mayHide = row.theme_origin == ThemeOrigin.VARIANT && (sureOf(row) == null || familyOf(row.name) != null)
                val hidden = if (mayHide) own(row.key)?.takeIf { it.origin in UNSURE } else null
                hidden?.let { row.copy(theme = it.theme, theme_origin = it.origin) } ?: row
            }
            val told = all.telling()
            val qualities = told.byQuality()
            // What the surer qualities replace tells nothing to a family: it would find something else the next time.
            val families = told.filter { it.theme_origin !in BUNDLED && (it.theme_origin !in UNSURE || sureOf(it) == null) }
                .groupBy { familyOf(it.name)?.let { family -> family to it.country } }
            fun sharedOf(row: SelectThemes): ThemeDetection? {
                val family = familyOf(row.name)?.let { families[it to row.country] }?.agreed()?.let { ThemeDetection(it, ThemeOrigin.FAMILY) }
                val others = qualities.others(row)
                val quality = sureOf(row) ?: (others.filter { it.theme_origin !in BUNDLED }.agreed() ?: others.agreed())?.let { ThemeDetection(it, ThemeOrigin.VARIANT) }
                return family ?: quality ?: if (row.theme_origin in SHARED) own(row.key) else null
            }
            return all.zip(stored).mapNotNull { (row, before) ->
                currentCoroutineContext().ensureActive()
                val found = when (row.theme_origin) {
                    in UNSURE -> sureOf(row) ?: ThemeDetection(row.theme, row.theme_origin ?: ThemeOrigin.UNDETERMINED)
                    in SHARED, in BELOW_SHARED -> sharedOf(row)
                    else -> null
                }
                found?.takeIf { it.theme != before.theme || it.origin != before.theme_origin }?.let { row.key to it }
            }
        }

        private fun List<SelectThemes>.agreed(): String? = mapNotNullTo(HashSet()) { it.theme }.singleOrNull()

        /** The theme of channel [key] without its family nor its other qualities. */
        private fun own(key: String): ThemeDetection? =
            channels.selectToClassifyByKey(sourceId, key, ::SelectToClassify).executeAsOneOrNull()?.classified(HashMap())?.let { ThemeDetection(it.theme, it.themeOrigin ?: ThemeOrigin.UNDETERMINED) }

        /** `Fictive 2`, `Fictive (only events)`: `fictive`; null for a name that is no member of a numbered family. */
        private fun familyOf(name: String): String? {
            val withoutEvents = if ('(' in name) EVENTS_MARK.replace(name, " ") else name
            val words = detectors.names.compared(withoutEvents)?.words ?: return null
            val stem = words.dropLastWhile { word -> word.all { it.isDigit() } }
            val isMember = withoutEvents != name || stem.size < words.size
            return if (isMember && stem.isNotEmpty()) detectors.names.keyOf(stem) else null
        }

        /** In the transaction of the first page: they are few. Whether one changed. */
        private fun classifyGroups(): Boolean {
            val changed = groups.selectAdults(sourceId).executeAsList().filter { isAdult(it) != (it.adult_found != 0L) }
            changed.forEach { groups.updateAdultFound(if (isAdult(it)) 1L else 0L, sourceId, it.key) }
            return changed.isNotEmpty()
        }

        private fun isAdult(group: SelectAdults) = group.adult != 0L || detectors.adults.isAdult(group.name)

        /** Those of the sections without group where enough of the channels are radios by what the provider says or by their names. */
        private fun radioSections(): Set<String> =
            channels.selectInSections(sourceId, SeparatorLines.SECTION).executeAsList().groupBy({ it.group_key }) { it.is_radio != 0L || detectors.radios.isRadio(it.name) }
                .filterValues { radios -> radios.count { it } * 100 >= radios.size * RADIO_SECTION_PERCENT }.keys.filterNotNull().toSet()

        private fun SelectToClassify.classified(themeOfCategories: MutableMap<String, String?>): Classification {
            val hinted = detectors.countries.detect(tvg_country, tvg_id, group_name, name, tvg_language, guideId = xmltv_id)
            val known = detectors.database.classify(hinted.place, tvg_id, xmltv_id, name)
            val country = known?.country?.takeUnless { opposesThePrefix(it.place) } ?: hinted
            val shown = ShownNames.of(name, detectors.countries.namePrefix(name))
            val theme = RADIO.takeIf { isRadio() }
                ?: ThemeBundles.platformOf(name, shown, tvg_id)?.let { ThemeDetection(it, ThemeOrigin.PLATFORM) }
                ?: genre(known?.theme, country.place, themeOfCategories) { detectors.database.near(country.place, tvg_id, name) }.let { if (isVod(it)) ThemeDetection(ThemeBundles.vod(it.theme), ThemeOrigin.VOD) else it }
            val isAdult = adult != 0L || detectors.adults.isAdult(name) || known?.isAdult == true
            val shownName = detectors.titleCase.of(shown).takeIf { it != name }
            return classification(country, theme, isAdult, shownName) { code -> detectors.variants.of(name, code) }
        }

        /** What the label of a section or of a group tells, looked for once for all the channels under it. */
        private inner class Label(text: String) {
            val platform by lazy(LazyThreadSafetyMode.NONE) { ThemeBundles.platformOfLabel(text) }
            val isVod by lazy(LazyThreadSafetyMode.NONE) { ThemeBundles.isVodLabel(text) }

            /** The one it names ([ThemeDetector.ofSection]), then the first one it names ([ThemeDetector.ofGroupOrName]). */
            val theme by lazy(LazyThreadSafetyMode.NONE) { detectors.themes.ofSection(text) }
            val firstTheme by lazy(LazyThreadSafetyMode.NONE) { detectors.themes.ofGroupOrName(text, null) }
        }

        private fun labelOf(text: String?): Label? = text?.let { labels.getOrPut(it) { Label(it) } }

        /** What says a channel is a regional one: the section it is in, or its group; null when neither does. */
        private fun regionalOf(section: Label?, group: Label?): ThemeDetection? = when (ThemeDictionary.REGIONAL) {
            section?.theme -> ThemeDetection(ThemeDictionary.REGIONAL, ThemeOrigin.PROVIDER_SECTION)
            group?.theme -> ThemeDetection(ThemeDictionary.REGIONAL, ThemeOrigin.GROUP_OR_NAME)
            else -> null
        }

        /** By its mark; or by its section or its group, for a channel no list knows. */
        private fun SelectToClassify.isVod(genre: ThemeDetection): Boolean = ThemeBundles.isMarkedVod(name) ||
            (genre.origin != ThemeOrigin.QORVEL_LIST && genre.origin != ThemeOrigin.PLATFORM && (labelOf(section)?.isVod == true || labelOf(group_name)?.isVod == true))

        /** The theme of a channel that is no radio and does not say it is of a platform; [listed] is what the database tells exactly. */
        private fun SelectToClassify.genre(
            listed: ThemeDetection?,
            place: DetectedPlace,
            themeOfCategories: MutableMap<String, String?>,
            wider: () -> NearTheme?,
        ): ThemeDetection {
            val near by lazy(LazyThreadSafetyMode.NONE, wider)
            val sectionLabel = labelOf(section)
            val groupLabel = labelOf(group_name)
            return REGIONAL.takeIf { detectors.generalists.isRegional(name) }
                ?: listed?.takeIf { it.origin == ThemeOrigin.QORVEL_LIST }
                ?: (sectionLabel?.platform ?: groupLabel?.platform)?.let { ThemeDetection(it, ThemeOrigin.PLATFORM) }
                // A list of a region also holds channels of one genre: they keep the one the database tells.
                ?: regionalOf(sectionLabel, groupLabel)?.takeIf { listed == null || listed.theme == GENERAL }
                ?: generalist(place)
                ?: listed
                ?: near(Nearness.SAME_COUNTRY, near, ThemeOrigin.IPTV_ORG_NEAR)
                ?: sectionLabel?.theme?.let { ThemeDetection(it, ThemeOrigin.PROVIDER_SECTION) }
                ?: (groupLabel?.firstTheme ?: detectors.themes.ofGroupOrName(null, name))?.let { ThemeDetection(it, ThemeOrigin.GROUP_OR_NAME) }
                ?: near(Nearness.OTHER_COUNTRY, near, ThemeOrigin.IPTV_ORG_OTHER_COUNTRY)
                ?: GENERALIST.takeIf { detectors.generalists.countryOf(name) != null && detectors.countries.namePrefix(name) != null }
                ?: near(Nearness.NETWORK, near, ThemeOrigin.IPTV_ORG_NETWORK)
                ?: EVENT.takeIf { ThemeBundles.isEventSlot(name, tvg_id) }
                ?: epg_channel_id?.let { themeOf(it, themeOfCategories) }?.takeIf { it.theme != null }
                ?: CATCH_UP.takeIf { ThemeBundles.isCatchUpBundle(name, tvg_id) }
                ?: UNDETERMINED
        }

        private fun near(nearness: Nearness, found: NearTheme?, origin: ThemeOrigin): ThemeDetection? =
            found?.takeIf { it.nearness == nearness }?.let { ThemeDetection(it.theme, origin) }

        private fun SelectToClassify.isRadio(): Boolean = is_radio != 0L || detectors.radios.isRadio(name) || group_key in radioSections

        /** The database found by a guide identifier the provider reused for a channel of another country: its prefix tells. */
        private fun SelectToClassify.opposesThePrefix(place: DetectedPlace): Boolean =
            detectors.countries.namePrefix(name)?.let { prefix -> detectors.countries.opposes(prefix, place) } == true

        /** A name of the list of large general channels, unless it is that of a channel of another country. */
        private fun SelectToClassify.generalist(place: DetectedPlace): ThemeDetection? {
            val listed = detectors.generalists.countryOf(name) ?: return null
            val country = (place as? DetectedPlace.Country)?.code
            return if (country == null || country == listed) GENERALIST else null
        }

        /**
         * The theme of more than half of the programmes; or, when enough of them have a category, of more than half of those. Without any
         * category, the genre their texts begin with tells, by the same rule.
         */
        private fun themeOf(
            guideChannel: Long,
            themeOfCategories: MutableMap<String, String?>,
        ): ThemeDetection = themes.getOrPut(guideChannel) {
            val read = programmes.selectCategories(guideChannel).executeAsList()
            val total = read.sumOf { it.programmes }
            val categorised = read.filter { !it.categories.isNullOrBlank() }
            if (categorised.isEmpty()) return@getOrPut if (total == 0L) UNDETERMINED else themeOfTexts(guideChannel, total)
            val counts = HashMap<String, Long>()
            categorised.forEach { (categories, count) ->
                val list = categories.orEmpty()
                themeOfCategories.getOrPut(list) { list.lines().firstNotNullOfOrNull { detectors.themes.ofCategory(it) } }
                    ?.let { counts[it] = (counts[it] ?: 0L) + count }
            }
            majority(counts, total, categorised.sumOf { it.programmes }, ThemeOrigin.GUIDE_CATEGORY)
        }

        private fun themeOfTexts(guideChannel: Long, total: Long): ThemeDetection {
            val counts = HashMap<String, Long>()
            var told = 0L
            programmes.selectTextHeads(guideChannel).executeAsList().forEach { head ->
                val genre = detectors.themes.genreOfText(head.sub_title_head) ?: detectors.themes.genreOfText(head.description_head) ?: return@forEach
                counts[genre] = (counts[genre] ?: 0L) + head.programmes
                told += head.programmes
            }
            return majority(counts, total, told, ThemeOrigin.GUIDE_TEXT).takeIf { it.theme != null } ?: UNDETERMINED
        }

        /** [counts] by theme, out of [total] programmes of which [told] tell their kind. */
        private fun majority(counts: Map<String, Long>, total: Long, told: Long, origin: ThemeOrigin): ThemeDetection {
            val isEnough = told >= MIX_PROGRAMMES && told * 100 >= total * MIX_PERCENT
            counts.entries.firstOrNull { (_, count) -> count * 2 > total || (isEnough && count * 2 > told) }?.let { return ThemeDetection(it.key, origin) }
            return GUIDE_MIX.takeIf { isMixed(counts.values, total) || (isEnough && isMixed(counts.values, told)) } ?: UNDETERMINED
        }

        /**
         * Programmes of all kinds, none of them most: a general channel. Enough of them must tell their kind, or a guide that
         * says little would be one.
         */
        private fun isMixed(known: Collection<Long>, total: Long): Boolean {
            val recognised = known.sum()
            return recognised >= MIX_PROGRAMMES && recognised * 100 >= total * MIX_PERCENT && known.size >= MIX_THEMES &&
                known.all { it * 2 <= recognised }
        }
    }

    /** The columns of a channel; origins are null as long as it was not looked at. */
    private data class Classification(
        val country: String?,
        val countryOrigin: CountryOrigin?,
        val theme: String?,
        val themeOrigin: ThemeOrigin?,
        val isAdult: Boolean,
        val variant: VariantFacts,
        /** The name the lists show, null when it is the delivered one. */
        val shownName: String?,
    )

    private fun SelectToClassify.stored() =
        Classification(country, country_origin, theme, theme_origin, adult_found != 0L, VariantFacts(variant_key, variant_rank.toInt(), variant_quality), shown_name)

    /** [variant] reads the name as one quality of a channel of the country found. */
    private fun classification(place: CountryDetection, theme: ThemeDetection, isAdult: Boolean, shownName: String?, variant: (String?) -> VariantFacts): Classification {
        val code = when (val found = place.place) {
            is DetectedPlace.Country -> found.code
            is DetectedPlace.Region -> found.code
            DetectedPlace.Undetermined -> null
        }
        return Classification(code, place.origin, theme.theme, theme.origin, isAdult, variant(code), shownName)
    }

    private companion object {
        val UNDETERMINED = ThemeDetection(null, ThemeOrigin.UNDETERMINED)
        val GENERALIST = ThemeDetection(GENERAL, ThemeOrigin.GENERALIST_LIST)
        val REGIONAL = ThemeDetection(ThemeDictionary.REGIONAL, ThemeOrigin.GENERALIST_LIST)
        val GUIDE_MIX = ThemeDetection(GENERAL, ThemeOrigin.GUIDE_MIX)
        val RADIO = ThemeDetection(ThemeBundles.RADIO, ThemeOrigin.RADIO)
        val EVENT = ThemeDetection(ThemeBundles.SPORT, ThemeOrigin.EVENT_SLOT)
        val CATCH_UP = ThemeDetection(ThemeBundles.ENTERTAINMENT, ThemeOrigin.CATCH_UP_BUNDLE)

        /** What the numbered family or the other qualities of a channel tell. */
        val SHARED = setOf(ThemeOrigin.FAMILY, ThemeOrigin.VARIANT)

        /** What comes after them: they tell a channel whose theme is told by one of these, or by nothing. */
        val BELOW_SHARED = setOf(
            ThemeOrigin.EVENT_SLOT, ThemeOrigin.GUIDE_CATEGORY, ThemeOrigin.GUIDE_MIX, ThemeOrigin.GUIDE_TEXT, ThemeOrigin.CATCH_UP_BUNDLE,
            ThemeOrigin.UNDETERMINED, null,
        )

        /** What another channel of the same name may tell: the other qualities, when surer, come before. */
        val UNSURE = setOf(ThemeOrigin.IPTV_ORG_OTHER_COUNTRY, ThemeOrigin.IPTV_ORG_NETWORK)

        /** What tells the bundle a channel is delivered in: never the theme of another one, only that of its other qualities for want of anything else. */
        val BUNDLED = setOf(ThemeOrigin.PLATFORM, ThemeOrigin.VOD)

        /** `(only events)`, `(events)`: one slot of a numbered family. */
        val EVENTS_MARK = Regex("\\((?:only )?events?\\)", RegexOption.IGNORE_CASE)

        /** A section without group whose names are radios that often is one of radios. */
        const val RADIO_SECTION_PERCENT = 15

        /** The theme of general channels in themes.json. */
        const val GENERAL = "general"

        /** A mixed guide: at least this many programmes whose kind is told, that many percent of them all, of that many kinds. */
        const val MIX_PROGRAMMES = 10
        const val MIX_PERCENT = 20
        const val MIX_THEMES = 2

        /** Channels classified and written at a time. */
        const val PAGE = 500L

        /** The sections of the system trace the bench times. */
        const val OPEN_SECTION = "ChannelClassifier.open"
        const val READ_SECTION = "ChannelClassifier.read"
        const val DETECT_SECTION = "ChannelClassifier.detect"
        const val SHARED_SECTION = "ChannelClassifier.shared"
        const val WRITE_SECTION = "ChannelClassifier.write"

        /** To be raised when the detection finds something else with the same dictionaries. */
        const val RULES = 9

        const val RULES_KEY = "classification_rules"
    }
}

/** Asks for the channels of [sourceId] to be classified again; in the transaction that makes what they hold stale. */
internal fun QorvelDatabase.askClassification(sourceId: String) = classificationDueQueries.ask(request = newRecordId(), source_id = sourceId)
