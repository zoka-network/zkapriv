package com.zoka.zkapriv.ui.quantic

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bug bounty ZB-1DNRVV (26/12/2026): incoming links never overwrite review, PIN or sending. */
class SendIncomingPaymentTest {
    @Test
    fun applies_only_when_editing_an_idle_form() {
        assertTrue(shouldApplyIncomingPayment(SendStep.Form, confirming = false, idle = true))
        assertFalse(shouldApplyIncomingPayment(SendStep.Form, confirming = true, idle = true))
        assertFalse(shouldApplyIncomingPayment(SendStep.Form, confirming = false, idle = false))
        assertFalse(shouldApplyIncomingPayment(SendStep.Review, confirming = false, idle = true))
        assertFalse(shouldApplyIncomingPayment(SendStep.Review, confirming = true, idle = true))
        assertFalse(shouldApplyIncomingPayment(SendStep.Review, confirming = false, idle = false))
    }
}
