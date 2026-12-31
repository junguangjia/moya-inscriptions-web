export interface RequiredCommunityMigration {
  readonly migrationId: string;
  readonly filename: string;
  readonly checksum: string;
}

/** Append-only community family; every applied file stays byte-identical. */
export const requiredCommunityMigrations: readonly RequiredCommunityMigration[] =
  Object.freeze([
    Object.freeze({
      migrationId: "20260912030000",
      filename: "20260912030000_community_identity_sessions.sql",
      checksum:
        "96cb752f6f36d7294b035c152c26a7337b45467df3a3c305fc42e010c772ef61",
    }),
    Object.freeze({
      migrationId: "20260912050000",
      filename: "20260912050000_community_comments_moderation.sql",
      checksum:
        "6be083ac66ebe477f893726447f168c539746198cfd96a76e6854cbe2e84f5f8",
    }),
    Object.freeze({
      migrationId: "20260912080000",
      filename: "20260912080000_community_direct_publication_default.sql",
      checksum:
        "21e051216b2246c716d5d97df28290e45bc181e36965e72812fc9bdf63d2ea1d",
    }),
    Object.freeze({
      migrationId: "20260912100000",
      filename: "20260912100000_community_moderation_reject_and_history.sql",
      checksum:
        "b672b6af018fdea53daf4fe405669e030fe3b1f923345686cabd3fd61ea09471",
    }),
    Object.freeze({
      migrationId: "20260913090000",
      filename: "20260913090000_author_community_foundations.sql",
      checksum:
        "36fa8fdecedd715b2f8f24d9fcb9040c776873f5b32eeedfac4050564a887d4e",
    }),
    Object.freeze({
      migrationId: "20260913100000",
      filename: "20260913100000_discussion_lifecycle.sql",
      checksum:
        "c5a3bbe7b96900d3600114ffe32f08b458fb71a6894827f3ef6f4a1aeb09dd04",
    }),
    Object.freeze({
      migrationId: "20260913110000",
      filename: "20260913110000_discovery_sequences.sql",
      checksum:
        "b1d86bce54f4b3b87a4577e21dc6290385118b5792576df25a84175bed610c11",
    }),
    Object.freeze({
      migrationId: "20260913120000",
      filename: "20260913120000_featured_operator_versions.sql",
      checksum:
        "1ec448477421f0f926b10db6461254ab2e092a7d21bc99201dc6bfa5b01063b0",
    }),
    Object.freeze({
      migrationId: "20260914090000",
      filename: "20260914090000_work_publishing_storage.sql",
      checksum:
        "c62bc3cd53e5704023905a70193ac7f304dfe7ab97c06fa0cf57f1975f1e4c21",
    }),
    Object.freeze({
      migrationId: "20260914091000",
      filename: "20260914091000_work_publishing_revisions.sql",
      checksum:
        "cfaedc3fd5396610c636500b169c206cdc351c4542842170c4efde269aeac148",
    }),
    Object.freeze({
      migrationId: "20260914092000",
      filename: "20260914092000_work_publishing_legacy_backfill.sql",
      checksum:
        "cb6238b56dd6f92b219a04f78443522a818010893f25cac4754f4c2e136aecba",
    }),
    Object.freeze({
      migrationId: "20260914093000",
      filename: "20260914093000_work_publishing_legacy_bridge.sql",
      checksum:
        "b5312208eb20df808b6e070748de4d377d84b105c123688b2b5882d1c98893fc",
    }),
    Object.freeze({
      migrationId: "20260914094000",
      filename: "20260914094000_work_publishing_legacy_authorship.sql",
      checksum:
        "c319ca35973bfbba07e9b112410e6e6eb994f3005ec485ad7fcb65f78055be6d",
    }),
    Object.freeze({
      migrationId: "20260915010000",
      filename: "20260915010000_featured_users.sql",
      checksum:
        "582b4c7f66cd8aec707ccaf89ff1969c567efc80640f89c5d3dcd5924e4143de",
    }),
    Object.freeze({
      migrationId: "20260916010000",
      filename: "20260916010000_community_access_indexes.sql",
      checksum:
        "3e19ec9a70f771d0207adb316d9c7dc171e073d348c1537f013876621b12d876",
    }),
    Object.freeze({
      migrationId: "20260916011000",
      filename: "20260916011000_receipt_timestamps.sql",
      checksum:
        "87555ee7e65f4537174bfb78dd1fb63a3cb738cf51a66658cb23791ebdb2f79d",
    }),
    Object.freeze({
      migrationId: "20260917010000",
      filename: "20260917010000_agent_administration.sql",
      checksum:
        "385bf7ca8c83241696d55ce5ba7d4ee53ac842da140a11fe78a00e0608a4c273",
    }),
    Object.freeze({
      migrationId: "20260917020000",
      filename: "20260917020000_agent_operation_criteria.sql",
      checksum:
        "91041dc7622e09169483b99b143a281d1a22518812916476914800e972c69350",
    }),
    Object.freeze({
      migrationId: "20260918010000",
      filename: "20260918010000_agent_connections.sql",
      checksum:
        "4813d376cc3f42430e1ba8cd7cc0af78675438e4fb96bf333d12c8435d7ff636",
    }),
    Object.freeze({
      migrationId: "20260918020000",
      filename: "20260918020000_agent_connection_provider_artifacts.sql",
      checksum:
        "ee7e7f095caf29e8dbee791860ccb355a6089df29132863f3ab1e894090f8320",
    }),
    Object.freeze({
      migrationId: "20260918030000",
      filename: "20260918030000_agent_connection_invariants.sql",
      checksum:
        "0129df8e9fbbbc34bc2b547e9a175439ea86e4028a297a3914373c91d7603202",
    }),
    Object.freeze({
      migrationId: "20260918040000",
      filename: "20260918040000_agent_connection_ledger_integrity.sql",
      checksum:
        "d77c3ec55f486e4fe4a0824a8c66a6fc82a3143eafc2c355985a6e48e0de7a6a",
    }),
    Object.freeze({
      migrationId: "20260918050000",
      filename: "20260918050000_agent_connection_destroyed_at_terminal.sql",
      checksum:
        "2697a0a800117c5e577de54d3c0c404a3118b6fabd4b50acba819c06a81351ea",
    }),
    Object.freeze({
      migrationId: "20260920010000",
      filename: "20260920010000_agent_connection_principal_identity.sql",
      checksum:
        "65584b1a8000ad2879e98daade02e43d0c706ec479036bbb0d5f7378ade84a37",
    }),
    Object.freeze({
      migrationId: "20260920020000",
      filename: "20260920020000_profile_background_and_permanent_media.sql",
      checksum:
        "231cfa57b254a7d8ad07246957d4a533018ab671fc1b0291c56b6d0115030d5a",
    }),
    Object.freeze({
      migrationId: "20260920050000",
      filename: "20260920050000_agent_connection_consent.sql",
      checksum:
        "275c00b664f741e509271a3c0eddefb4005b1287906fba121c4383ab56cdab8e",
    }),
    Object.freeze({
      migrationId: "20260920060000",
      filename: "20260920060000_agent_connection_identity_frozen.sql",
      checksum:
        "935dd22ad52adbfd41472a278156cb2c5ea14c778847fafcf2235d9ab9f175d5",
    }),
    Object.freeze({
      migrationId: "20260920070000",
      filename: "20260920070000_agent_connection_identity_reason.sql",
      checksum:
        "cf8c097f58714c7b89973a5963e159bae2e980db39c1b759fee614054f4187f4",
    }),
    Object.freeze({
      migrationId: "20260920080000",
      filename: "20260920080000_agent_connection_client_slug.sql",
      checksum:
        "c028c328bf0d26bcb1d5a4e5614d485957a99d926b52b01735348daa1bf6b6c3",
    }),
    Object.freeze({
      migrationId: "20260921010000",
      filename: "20260921010000_agent_connection_one_per_client.sql",
      checksum:
        "87cb58fb59ed83544fe41379939cca832e50d89a49e80d43f39cfedcd89ec9bd",
    }),
    Object.freeze({
      migrationId: "20260922010000",
      filename: "20260922010000_email_phone_login_identities.sql",
      checksum:
        "6441c9d4d6cf9e3b10274fe0c47b8328f9e5e8a2da7a967c0b54c8c6f83330ea",
    }),
    Object.freeze({
      migrationId: "20260922011000",
      filename: "20260922011000_auth_failure_rows_and_receipt_seal.sql",
      checksum:
        "cef51df23c932f2efe7b0259e120a726172af78cccef5759f848c640f14ccbf0",
    }),
    Object.freeze({
      migrationId: "20260922020000",
      filename: "20260922020000_notification_foundation.sql",
      checksum:
        "fe4f4ce057e3b3d0fc3092ae85b1358ab5a4492be0288cff318135d1caa51656",
    }),
    Object.freeze({
      migrationId: "20260922030000",
      filename: "20260922030000_threads.sql",
      checksum:
        "7f55816b0de03f4a13fdc79c8db4d661590646ed1b03c09e19067dbd8b2d9d59",
    }),
    Object.freeze({
      migrationId: "20260922031000",
      filename: "20260922031000_article_discussion_target.sql",
      checksum:
        "b378c94945016f84ef2df82a39159a17bf1db387861d99ff1afdc9577cb1638e",
    }),
    Object.freeze({
      migrationId: "20260922032000",
      filename: "20260922032000_direct_messages.sql",
      checksum:
        "a97b63b085612a883f95bcb14a56d629ac5ff3c75892aed4ab462e9940dd444d",
    }),
    Object.freeze({
      migrationId: "20260930010000",
      filename: "20260930010000_password_credentials_and_studio.sql",
      checksum:
        "4774f8a17ee2fb249f00bf58bf05ca9489a7fb5e0fb415e64c74842904de2b74",
    }),
    Object.freeze({
      migrationId: "20260930020000",
      filename: "20260930020000_article_authoring.sql",
      checksum:
        "b402302332fbcb593376fb429ab8cceb72ea8c43eb154b2b126f08797c37d27e",
    }),
    Object.freeze({
      migrationId: "20260930030000",
      filename: "20260930030000_article_authoring_delegation.sql",
      checksum:
        "7220564f1578105597902b151dc1ee5d1e902c3eaf2d0a0aec7c46aa2cab445c",
    }),
    Object.freeze({
      migrationId: "20260930040000",
      filename: "20260930040000_article_consent_uid_check.sql",
      checksum:
        "7eada86a6707ff2aae73055f31629af3de810dc4fecadef4edcd46df09f05b05",
    }),
    Object.freeze({
      migrationId: "20261001010000",
      filename: "20261001010000_profile_studio_name_suffix.sql",
      checksum:
        "e87e1fb157c220be2695bd7eb54093b9467138d72be31d1dd1b0cbc7803f561d",
    }),
    Object.freeze({
      migrationId: "20261001020000",
      filename: "20261001020000_article_draft_deletion.sql",
      checksum:
        "f5aec5a753968fbc29861f4dfffe3bf1ae945ca3f15db8fc0a717ca73c21a598",
    }),
    Object.freeze({
      migrationId: "20261002010000",
      filename: "20261002010000_login_lookup_version_rotation.sql",
      checksum:
        "01047b9b79f92b0aff9d52a0cff9d8a8c5bf1e7a0e6c8ad7c63f5f7df2b977da",
    }),
    Object.freeze({
      migrationId: "20261002020000",
      filename: "20261002020000_article_connection_environments.sql",
      checksum:
        "47984e4202ab4fe4b27c890f686081d9364dfdb388658147362d3885d5ab343c",
    }),
    Object.freeze({
      migrationId: "20261003010000",
      filename: "20261003010000_operator_password_accounts.sql",
      checksum:
        "5b4b2937e392cfba0a52074007a1bdb1e0be2c05834641fd55db68dbbbb8c36b",
    }),
    Object.freeze({
      migrationId: "20261004010000",
      filename: "20261004010000_unified_media_renditions.sql",
      checksum:
        "8141be52c2ba205b46fd7562859aac155a22eebb768dd149862ad5d62d08a1db",
    }),
    Object.freeze({
      migrationId: "20261004020000",
      filename: "20261004020000_catalog_media_delivery.sql",
      checksum:
        "61b66ed22843b23df1bf2de6f5d3f2ba5cef7b89053ddbe3e49d1fa2cd2656dc",
    }),
    Object.freeze({
      migrationId: "20261008010000",
      filename: "20261008010000_media_publication.sql",
      checksum:
        "f02dab9e9ba3936018633fcba9661e243f4aea04a8d5949dccccbcafcee78618",
    }),
    Object.freeze({
      migrationId: "20261014010000",
      filename: "20261014010000_profile_media_renditions.sql",
      checksum:
        "8fc69fe79258d77d349dbf6cb1108bf581d5600b4624d46dff7e7e923271d927",
    }),
    Object.freeze({
      migrationId: "20261016010000",
      filename: "20261016010000_publishing_preview_first.sql",
      checksum:
        "0ba52ca247a84c9067c5638b4b192907b930da797d3dfd5ecb08f27122fda651",
    }),
    Object.freeze({
      migrationId: "20261019010000",
      filename: "20261019010000_product_analytics.sql",
      checksum:
        "0b587658175940c52e3c87a0333db235910789a364101269e0a89475f5c36b56",
    }),
    Object.freeze({
      migrationId: "20261019020000",
      filename: "20261019020000_upload_timing_instrumentation.sql",
      checksum:
        "12352f71f9638fa14c341b355d18a1c706342e30ca0d2dd0f875a097baceb1cf",
    }),
    Object.freeze({
      migrationId: "20261020010000",
      filename: "20261020010000_catalog_zoom_blocks.sql",
      checksum:
        "20c67764f5d17dba94153796a2b565273d37e5fcb2977e8ee0ac78aab6f5d71c",
    }),
    Object.freeze({
      migrationId: "20261020160000",
      filename: "20261020160000_catalog_delivery_prepares.sql",
      checksum:
        "6cf7fd44b782fc47605d04c413c3b293b1fdd74b708d898929428ab8c18266ae",
    }),
    Object.freeze({
      migrationId: "20261023010000",
      filename: "20261023010000_registration_invitations.sql",
      checksum:
        "f35ffd7b4b821e9e77403470359a22491bac52f257f2679e845969741f9f69ea",
    }),
    Object.freeze({
      migrationId: "20261023020000",
      filename: "20261023020000_registration_invitation_xid_cast.sql",
      checksum:
        "1e3ee548c29d7ef882ee6b3d8caf6a0a062ce5bf0387c76ddc5acad3d5dade63",
    }),
    Object.freeze({
      migrationId: "20261024010000",
      filename: "20261024010000_catalog_publication_scope.sql",
      checksum:
        "82fab0de2dc95689ea474061d8ca52eed70217f3986ed02e21455e0b3b773062",
    }),
    Object.freeze({
      migrationId: "20261024020000",
      filename: "20261024020000_settings_feedback.sql",
      checksum:
        "a6171783015550bf523c783a343d242f04304309e13d4dbb2a0c352c07e2bc55",
    }),
    Object.freeze({
      migrationId: "20261024030000",
      filename: "20261024030000_feedback_images.sql",
      checksum:
        "8a4bf216f57f66c05683aee08a21bcdfe6c0a499ef4a1d9e754353efc27f1ca7",
    }),
    Object.freeze({
      migrationId: "20261025010000",
      filename: "20261025010000_reporting_appeals.sql",
      checksum:
        "63eac63c6a36efc98ae787ac81b917fdefb5697bb20a7d82cfacc863cc218aae",
    }),
    Object.freeze({
      migrationId: "20261026010000",
      filename: "20261026010000_appeal_session_scope.sql",
      checksum:
        "b5938b21197af3de2f60cb0af1b550ca33347589974e0948fdc60795de891190",
    }),
    Object.freeze({
      migrationId: "20261026020000",
      filename: "20261026020000_phone_registration_invitations.sql",
      checksum:
        "0fe727a146b52b58fe9268b77b74dea140260509b226caeec63571acab6ecc85",
    }),
    Object.freeze({
      migrationId: "20261027010000",
      filename: "20261027010000_account_deletion.sql",
      checksum:
        "06f8c363b7480e275e7dcd49a97a5a297987bb4ed9b3b3d4c8c87a882920282b",
    }),
    Object.freeze({
      migrationId: "20261028010000",
      filename: "20261028010000_analytics_ip_retention_60_days.sql",
      checksum:
        "b65868582750b1e3a688680eb1f32a57bddf0d607d87d473a838de6e72045e64",
    }),
    Object.freeze({
      migrationId: "20261102010000",
      filename: "20261102010000_comment_inline_images.sql",
      checksum:
        "82c9b6c6fb2717c9c55443276b8d6c3455911416207ad2f4e7f35b746a23de6d",
    }),
    Object.freeze({
      migrationId: "20261104010000",
      filename: "20261104010000_ai_operator_locate_indexes.sql",
      checksum:
        "f7a6ef6f04d2e26979b0729894fd66ff2295df749d4e0129d6eaa2853b74f769",
    }),
    Object.freeze({
      migrationId: "20261105010000",
      filename: "20261105010000_article_consent_resume_secret.sql",
      checksum:
        "c0cb86283d3be046ea996d3cb39b4458821b7736e3478bd498a6906bf541e074",
    }),
    Object.freeze({
      migrationId: "20261105020000",
      filename: "20261105020000_agent_connection_operator_preset.sql",
      checksum:
        "28ec63580b7f47b9abb5acff878bbf1cf7d574e0c7d6caca59dc7d473381b970",
    }),
    Object.freeze({
      migrationId: "20261105030000",
      filename: "20261105030000_agent_connection_resume_secret.sql",
      checksum:
        "79feb364bad349cabb158ee8d6de365d902b4df0605c56b62ce457206b20e233",
    }),
    Object.freeze({
      migrationId: "20261105235900",
      filename: "20261105235900_timeline_entries.sql",
      checksum:
        "88707774c7ab2920de79a1a15dffbd2d2ad3512d4b873f3c0cb4b0b663c8a258",
    }),
    Object.freeze({
      migrationId: "20261107010000",
      filename: "20261107010000_timeline_entry_posts.sql",
      checksum:
        "bc5130d75e357fabc76d3271f3528ec17bb813d9bf838674d3412338d13a5a0f",
    }),
    Object.freeze({
      migrationId: "20261129010000",
      filename: "20261129010000_user_proposed_threads.sql",
      checksum:
        "be3332d3f3b8b9b51b3931b8274aae3df7607d16e31314f272a22bf764e091fd",
    }),
    Object.freeze({
      migrationId: "20261201010000",
      filename: "20261201010000_discover_queues.sql",
      checksum:
        "58c647ea83a26403df071141af2f364a5db4c61b332b0978d27d5a45d3e0e954",
    }),
    Object.freeze({
      migrationId: "20261205010000",
      filename: "20261205010000_author_cascade_comment_deletion.sql",
      checksum:
        "676dcff12234e963fe247783b839e7fd9139edccabbefcff9208f5404017d9e6",
    }),
    Object.freeze({
      migrationId: "20261206010000",
      filename: "20261206010000_publishing_direct_upload_tasks.sql",
      checksum:
        "bf66f1b88ac4ab4e274d2138f420697f21c9f6c4541427b5e5c2ae1e9416c269",
    }),
    Object.freeze({
      migrationId: "20261211010000",
      filename: "20261211010000_publishing_direct_part_bytes.sql",
      checksum:
        "0fa962a13534e5e05563fcfe30ddb895cbe2b1c02213660b930db61904865634",
    }),
    Object.freeze({
      migrationId: "20261227001000",
      filename: "20261227001000_thread_answer_discussion.sql",
      checksum:
        "594274d20eabf7eb26d255c98034c5e9497469a8dadc1b63c74414f65943a1d4",
    }),
    Object.freeze({
      migrationId: "20261230010000",
      filename: "20261230010000_article_moderation_after_draft_deletion.sql",
      checksum:
        "7dfd4e1f5616dbf3248ca24ced5aa68745a914193ba7e4c81086b6f051745de4",
    }),
  ]);
