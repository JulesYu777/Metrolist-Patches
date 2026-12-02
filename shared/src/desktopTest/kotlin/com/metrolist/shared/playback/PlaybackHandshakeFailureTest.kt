package com.metrolist.shared.playback

import java.io.EOFException
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLProtocolException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackHandshakeFailureTest {
    @Test
    fun eofDuringHandshakeReachesNetworkRecoveryThroughWrappers() {
        val handshake = SSLHandshakeException("Remote host terminated the handshake")
        handshake.initCause(IOException("transport wrapper", EOFException("SSL peer shut down incorrectly")))
        val error = IOException("source wrapper", handshake)
        val failure = PlaybackFailure("audio_stream", "test", cause = error)
        assertEquals(PlaybackFailureCategory.NETWORK, failure.category)
        assertTrue(PlaybackNetworkRecovery.handles(failure, PlaybackFailureCategory.UNKNOWN))
        assertEquals(
            PlaybackRecoveryAction.INVALIDATE_NETWORK,
            PlaybackRecoveryPolicy.decide(failure.category, PlaybackRecoveryBudget.starting(0L), 0L).action,
        )
        assertEquals(
            PlaybackRecoveryAction.NONE,
            PlaybackRecoveryPolicy.decide(failure.category, PlaybackRecoveryBudget.starting(0L), 30_000L).action,
        )
    }

    @Test
    fun sslAndIoFailuresWithoutHandshakeEofAreNotConnectivityFailures() {
        val failures =
            listOf(
                EOFException(),
                IOException(),
                SSLException("Remote host terminated the handshake", EOFException()),
                SSLProtocolException("protocol mismatch"),
                SSLHandshakeException("Remote host terminated the handshake"),
            )
        for (error in failures) assertNotNetwork(IOException("wrapper", error))
    }

    @Test
    fun handshakePreservesNestedSocketAndTimeoutClassification() {
        assertEquals(
            PlaybackFailureCategory.NETWORK,
            PlaybackFailureClassifier.fromThrowable(SSLHandshakeException("connection reset").apply { initCause(SocketException()) }),
        )
        assertEquals(
            PlaybackFailureCategory.TIMEOUT,
            PlaybackFailureClassifier.fromThrowable(SSLHandshakeException("handshake timed out").apply { initCause(SocketTimeoutException()) }),
        )
    }

    @Test
    fun certificateTrustAndHostnameValidationNeverBecomeNetworkRecovery() {
        val validationFailures =
            listOf(
                CertificateException("untrusted certificate", EOFException()),
                CertificateExpiredException().apply { initCause(EOFException()) },
                CertPathValidatorException("trust path rejected", EOFException()),
                SSLPeerUnverifiedException("hostname or pin rejected").apply { initCause(EOFException()) },
            )
        for (validation in validationFailures) {
            assertNotNetwork(IOException("wrapper", validation))
            assertNotNetwork(
                SSLHandshakeException("Remote host terminated the handshake").apply { initCause(validation) },
            )
        }
    }

    private fun assertNotNetwork(error: Throwable) {
        val category = PlaybackFailureClassifier.fromThrowable(error)
        assertEquals(PlaybackFailureCategory.UNKNOWN, category)
        assertFalse(PlaybackNetworkRecovery.handles(category))
        assertFalse(
            PlaybackRecoveryPolicy.decide(category, PlaybackRecoveryBudget.starting(0L), 0L).action ==
                PlaybackRecoveryAction.INVALIDATE_NETWORK,
        )
    }
}
