package com.artvenn.app.benchmark

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.artvenn.app.ArtVennApplication
import com.artvenn.app.graph.AppGraph
import com.artvenn.reading.ReaderIdentity
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.CredentialRole
import com.artvenn.reading.account.CredentialSnapshot
import com.artvenn.reading.account.SessionCredential
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Benchmark build only (A2b r7 criterion 5, P1 signed-in cold start; apps/android/PERFORMANCE.md):
 * the seeding hook of `StartupBenchmark.coldStartSignedIn`. The release and debug variants do not
 * contain it. The journey sends it an explicit broadcast from the shell before each measured start
 * (`am broadcast`; the receiver requires `android.permission.DUMP`, which only the shell and the
 * system hold).
 *
 * It stores a synthetic account as the current account, as a sign-in before the launch would have
 * left it: its public profile beside a credential sealed by the product's own store and Keystore
 * key. The credential is a synthetic value the Backend refuses, so after the first frame the
 * identity check makes the app a guest again (ruling 3) and the next iteration seeds again. Other
 * held accounts are kept (they become 其他账户). It also gives the account the stored 发现 cards of
 * the warm-up launch, so the signed-in start is measured with cached content like the guest start.
 *
 * Answers [SEEDED] as the broadcast result once the store is written, or [FAILED].
 *
 * With the action [ACTION_CHECK_GUEST] it stores nothing and only reports whether an account is current
 * ([GUEST] or [SIGNED_IN]), from the public part of the store (no cipher, no Keystore key). The guest
 * cold start (`StartupBenchmark.coldStartWithCachedDiscover`) asks before its warm-up launch, so a
 * device left signed in fails the guest measurement instead of measuring a signed-in start.
 */
class SignedInSeedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val graph = (context.applicationContext as ArtVennApplication).graph
        val checkOnly = intent.action == ACTION_CHECK_GUEST
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            pending.resultCode = try {
                if (checkOnly) {
                    if (graph.credentialStore.snapshot().current == null) GUEST else SIGNED_IN
                } else {
                    seed(graph)
                    SEEDED
                }
            } catch (_: Exception) {
                FAILED
            }
            pending.finish()
        }
    }

    private suspend fun seed(graph: AppGraph) {
        val profile = AccountProfile(SEED_ACCOUNT_ID, SEED_HANDLE, SEED_DISPLAY_NAME)
        // The cards the warm-up launch stored: those of the account current before the seed, or the guest's.
        val warmed = graph.credentialStore.serialized {
            val before = snapshot.current?.accountId?.takeUnless { it == SEED_ACCOUNT_ID } ?: ReaderIdentity.GUEST
            val record = seal(profile, SessionCredential(SYNTHETIC_SEED_CREDENTIAL, SEED_EXPIRES_AT), CredentialRole.ACCOUNT)
            val kept = snapshot.records.filterNot { it.accountId == SEED_ACCOUNT_ID }
            commit(CredentialSnapshot(record.entryId, listOf(record) + kept))
            before
        }
        // The receiver runs before a measured cold start. Bind its writer to the newly
        // stored account just as startup does. A refused write is not a cached start.
        graph.startupSession.await()
        check(graph.readerIdentity == SEED_ACCOUNT_ID)
        val cards = checkNotNull(
            graph.snapshotsFor(warmed).readDiscover() ?: graph.snapshotsFor(ReaderIdentity.GUEST).readDiscover(),
        )
        check(cards.entries.isNotEmpty())
        val target = graph.snapshotsFor(SEED_ACCOUNT_ID)
        check(target.writeDiscover(cards) && target.readDiscover() == cards)
    }

    companion object {
        /** The broadcast result once the synthetic account is stored. */
        const val SEEDED: Int = 1

        /** The broadcast result when the store could not be written or read. */
        const val FAILED: Int = 2

        /** The broadcast action that only reports whether an account is current. */
        const val ACTION_CHECK_GUEST: String = "com.artvenn.app.benchmark.CHECK_GUEST"

        /** The [ACTION_CHECK_GUEST] result when no account is current. */
        const val GUEST: Int = 3

        /** The [ACTION_CHECK_GUEST] result when an account is current. */
        const val SIGNED_IN: Int = 4

        /** A well-formed account id that no Development account has. */
        const val SEED_ACCOUNT_ID: String = "user-0000000000000000000000000000beef"
        private const val SEED_HANDLE = "benchmark-reader"
        private const val SEED_DISPLAY_NAME = "基准读者"

        /** In the credential grammar (43 characters) and refused by the Backend. */
        private const val SYNTHETIC_SEED_CREDENTIAL = "synthetic_benchmarkSeedRefusedByTheBackend0"
        private const val SEED_EXPIRES_AT = "2099-01-01T00:00:00.000Z"
    }
}
