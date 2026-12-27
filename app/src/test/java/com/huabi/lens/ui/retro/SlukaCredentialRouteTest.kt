package com.huabi.lens.ui.retro

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pure checks for how Sluka settings maps the user/password fields to the
 * pairing-code vs. ordinary sign-in calls.
 */
class SlukaCredentialRouteTest {

    @Test fun `blank user with a pairing code in password is a code sign in`() {
        assertEquals(
            SlukaCredentialRoute.CODE_IN_PASSWORD,
            slukaCredentialRoute("", "ABCD-EFGH"),
        )
        assertEquals(
            SlukaCredentialRoute.CODE_IN_PASSWORD,
            slukaCredentialRoute("   ", "abcd efgh"),
        )
    }

    @Test fun `password blank with a pairing code in user is a code sign in`() {
        assertEquals(
            SlukaCredentialRoute.CODE_IN_USER,
            slukaCredentialRoute("ABCD-EFGH", ""),
        )
        assertEquals(
            SlukaCredentialRoute.CODE_IN_USER,
            slukaCredentialRoute(" abcd efgh ", ""),
        )
    }

    @Test fun `ordinary user and password is a password sign in`() {
        assertEquals(
            SlukaCredentialRoute.PASSWORD,
            slukaCredentialRoute("alex", "secret"),
        )
    }

    @Test fun `both fields blank is a password sign in`() {
        assertEquals(
            SlukaCredentialRoute.PASSWORD,
            slukaCredentialRoute("", ""),
        )
    }

    @Test fun `a code is only accepted when the other credential field is empty`() {
        assertEquals(
            SlukaCredentialRoute.PASSWORD,
            slukaCredentialRoute("ABCD-EFGH", "secret"),
        )
        assertEquals(
            SlukaCredentialRoute.PASSWORD,
            slukaCredentialRoute("alex", "ABCD-EFGH"),
        )
    }

    @Test fun `short or invalid codes stay a password sign in`() {
        assertEquals(
            SlukaCredentialRoute.PASSWORD,
            slukaCredentialRoute("", "ABC"),
        )
        assertEquals(
            SlukaCredentialRoute.PASSWORD,
            slukaCredentialRoute("", "ABCD-EFGI"),
        )
        assertEquals(
            SlukaCredentialRoute.PASSWORD,
            slukaCredentialRoute("ABCD-EFG0", ""),
        )
    }
}
