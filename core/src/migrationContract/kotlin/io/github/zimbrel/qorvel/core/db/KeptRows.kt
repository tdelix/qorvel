package io.github.zimbrel.qorvel.core.db

/** What a database of a former version holds before it is migrated, on the JVM and on API 24. Fictive values only. */
object KeptRows {
    /** In the tables that every version from 31 on has. */
    val OF_EVERY_VERSION = listOf(
        "INSERT INTO source (id, type, name, host, created_at, updated_at) VALUES ('src-1', 'XTREAM', 'Fictive', 'example.invalid', 3, 4)",
        "INSERT INTO source_secret (source_id, cipher, updated_at) VALUES ('src-1', x'0102', 4)",
        "INSERT INTO epg_source (id, url_cipher, refresh_interval_ms, created_at, updated_at) VALUES ('guide-1', x'03', 9, 5, 6)",
        "INSERT INTO source_epg (source_id, epg_source_id, origin) VALUES ('src-1', 'guide-1', 'MANUAL')",
        "INSERT INTO profile (id, name, created_at, updated_at) VALUES ('one', '@default', 1, 2)",
        "INSERT INTO history (profile_id, source_id, channel_key, watched_at, watched_ms) VALUES ('one', 'src-1', 'a', 7, 60000)",
        "INSERT INTO overlay_field (record_id, field, value_text, hlc_time, hlc_counter, device_id) VALUES ('layout/one', 'ranking', 'provider', 8, 0, 'device-a')",
        "INSERT INTO overlay_set (record_id, element, tag, removed_at) VALUES ('hidden/one', 'group/src-1/g', '9-0-device-a', NULL)",
        "INSERT INTO device_setting (key, value, updated_at) VALUES ('fictive_setting', 'kept', 5)",
    )

    /** With those above, something in each table of version 33. */
    val OF_VERSION_33 = listOf(
        "INSERT INTO overlay_field (record_id, field, value_text, value_integer, hlc_time, hlc_counter, device_id, value_cipher, value_digest) VALUES " +
            "('playlist/one/L', 'name', 'Evening', NULL, 9, 0, 'device-a', NULL, NULL), ('playlist/one/L', 'first_number', NULL, 100, 9, 1, 'device-a', NULL, NULL), " +
            "('movie_category_meta/src-1/7', 'delivered_name', 'Action', NULL, 9, 2, 'device-a', NULL, NULL), " +
            "('order/one/series_categories', 'series_category/src-1/21', 'V', NULL, 9, 3, 'device-a', NULL, NULL), " +
            "('channel_meta/src-1/a', 'logo', NULL, NULL, 9, 4, 'device-a', x'0a', 'd')",
        "INSERT INTO overlay_set (record_id, element, tag, removed_at) VALUES ('playlist/one/L', 'channel/src-1/a', '9-1-device-a', NULL), " +
            "('hidden_categories/one', 'movie_category/src-1/7', '9-2-device-a', NULL), ('favorites/one', 'channel/src-1/a', '9-3-device-a', 12)",
        "INSERT INTO movie_resume (profile_id, source_id, movie_key, position_ms, duration_ms, updated_at) VALUES ('one', 'src-1', 'm', 1000, NULL, 8)",
        "INSERT INTO episode_resume (profile_id, source_id, series_key, episode_key, position_ms, duration_ms, updated_at) VALUES ('one', 'src-1', 's', 'e2', 1000, 9000, 8)",
        "INSERT INTO series_watched (profile_id, source_id, series_key, episode_key, updated_at) VALUES ('one', 'src-1', 's', 'e2', 8)",
        "INSERT INTO episode_seen (profile_id, source_id, series_key, episode_key, seen_at) VALUES ('one', 'src-1', 's', 'e1', 7)",
        "INSERT INTO reminder (id, profile_id, source_id, channel_key, start, stop, title, in_guide, created_at) VALUES ('r', 'one', 'src-1', 'a', 20, 30, 'Fictive', 1, 5)",
        "INSERT INTO provider_group (source_id, key, name, sort_order) VALUES ('src-1', 'g', 'Group', 0)",
        "INSERT INTO channel (source_id, key, name, number, group_key, provider_stream_id, tvg_id) VALUES ('src-1', 'a', 'One', 4, 'g', '1', 'one.example')",
        "INSERT INTO channel_import (source_id, key, sort_order, fingerprint, name, provider_stream_id) VALUES ('src-1', 'a', 0, 'f', 'One', '1')",
        "INSERT INTO channel_appeared (source_id, key, appeared_at) VALUES ('src-1', 'a', 6)",
        "INSERT INTO classification_due (source_id, request) VALUES ('src-1', 'r')",
        "INSERT INTO source_guide (source_id, position, url_cipher) VALUES ('src-1', 0, x'04')",
        "INSERT INTO group_turnover (source_id, key, gone_name, noted_at) VALUES ('src-1', 'old', 'Old', 6)",
        "INSERT INTO rename_proposal (source_id, gone, became, gone_name, new_name, reasons, score, found_at) VALUES ('src-1', 'channel/src-1/b', 'channel/src-1/a', 'B', 'A', 'NAME', 9, 6)",
        "INSERT INTO epg_channel (id, epg_source_id, xmltv_id, display_names) VALUES (1, 'guide-1', 'one.example', 'One')",
        "INSERT INTO epg_match (source_id, channel_key, epg_source_id, xmltv_id, method, score) VALUES ('src-1', 'a', 'guide-1', 'one.example', 'TVG_ID', 100)",
        "INSERT INTO programme (id, epg_channel_id, start, stop) VALUES (1, 1, 20, 30)",
        "INSERT INTO programme_text (programme_id, lang, title) VALUES (1, 'fr', 'Fictive')",
        "INSERT INTO movie_category (source_id, key, name, sort_order) VALUES ('src-1', '7', 'Action', 0)",
        "INSERT INTO movie (source_id, key, name, category_key, poster_cipher, extension) VALUES ('src-1', 'm', 'Movie', '7', x'05', 'mkv')",
        "INSERT INTO movie_import (source_id, key, name, extension) VALUES ('src-1', 'm', 'Movie', 'mkv')",
        "INSERT INTO series_category (source_id, key, name, sort_order) VALUES ('src-1', '21', 'Drama', 0)",
        "INSERT INTO series (source_id, key, name, category_key, poster_cipher) VALUES ('src-1', 's', 'Series', '21', x'06')",
        "INSERT INTO series_import (source_id, key, name) VALUES ('src-1', 's', 'Series')",
        "INSERT INTO episode (source_id, series_key, key, season, number, title, duration_ms, extension, image_cipher, sort_order) VALUES ('src-1', 's', 'e1', 1, 1, 'Pilot', 9000, 'mkv', x'07', 0)",
        "INSERT INTO episode_list (source_id, series_key, read_at) VALUES ('src-1', 's', 6)",
        "INSERT INTO effective_list (profile_id, request, list_id, made_for) VALUES ('one', 'r', 1, 'r')",
        "INSERT INTO effective_group (list_id, id, position, key) VALUES (1, 1, 0, 'favorites')",
        "INSERT INTO effective_channel VALUES (1, 'src-1', 'a', 1, 0, 1, 0, 1, 0, 1, 0)",
        "INSERT INTO effective_member (list_id, group_id, position, source_id, channel_key) VALUES (1, 1, 0, 'src-1', 'a')",
        "INSERT INTO effective_variant (list_id, source_id, channel_key, position, member_key) VALUES (1, 'src-1', 'a', 0, 'a')",
    )

    /** With [OF_EVERY_VERSION], something in each table of version 34. */
    val OF_VERSION_34 = OF_VERSION_33 + listOf(
        "INSERT INTO series_summary (source_id, key, summary) VALUES ('src-1', 's', 'Cut short')",
        "INSERT INTO episode_summary (source_id, series_key, key, summary) VALUES ('src-1', 's', '', 'Told whole'), ('src-1', 's', 'e1', 'The first one')",
    )

    /** With [OF_EVERY_VERSION], something in each table of version 35, the last one published without a vault, and in what the titles are sorted by. */
    val OF_VERSION_35 = OF_VERSION_34 + listOf(
        "INSERT INTO movie (source_id, key, name, extension, added_at, year, rating, sort_order, sort_name) VALUES ('src-1', 'n', 'Sorted', 'mkv', 1700000000, 1999, 7.5, 3, 'sorted')",
        "INSERT INTO series (source_id, key, name, added_at, year, rating, sort_order, sort_name) VALUES ('src-1', 't', 'Sorted', 1700000000, 2001, 8.0, 4, 'sorted')",
    )

    /** With [OF_EVERY_VERSION], something in each table of version 37, the last one with a single list for each profile. */
    val OF_VERSION_37 = OF_VERSION_35 + listOf(
        "INSERT INTO vault (id, vault_id, recovery_x25519, recovery_ed25519, last_counter, created_at) VALUES (1, zeroblob(16), zeroblob(32), zeroblob(32), 5, 9)",
        "INSERT INTO keyring (version, epoch, sha256, sealed, accepted_at) VALUES (1, 1, zeroblob(32), x'08', 9)",
        "INSERT INTO outbox (record_id, item, is_element, created_at) VALUES ('layout/one', 'ranking', 0, 1)",
        "INSERT INTO sync_cursor (storage_id, position, updated_at) VALUES ('fictive', '12', 3)",
        "INSERT INTO entry_seen (author, counter, body_sha256) VALUES (zeroblob(16), 1, zeroblob(32))",
        "INSERT INTO counters_covered (author, seen) VALUES (zeroblob(16), '1')",
        "INSERT INTO snapshot_read (storage_id, epoch, entry_count, byte_count, is_whole) VALUES ('fictive', 1, 2, 3, 1)",
        "INSERT INTO movie_seen (profile_id, source_id, movie_key, seen_at) VALUES ('one', 'src-1', 'm', 7)",
        "INSERT INTO profile (id, name, created_at, updated_at) VALUES ('two', 'Fictive', 3, 4)",
        "INSERT INTO effective_list (profile_id, request, list_id, made_for) VALUES ('two', 'later', 2, 'before')",
    )
}
