package org.gingerbread.cartracker;

import java.util.Locale;

/**
 * Zero-dependency standalone JVM unit test suite verifying all pure-Java core logic:
 * - Phone number last-10-digits normalization and fail-closed authorization
 * - SMS command parsing (g0, g1..g1440, stop, off, rejection of invalid/normal text)
 * - Neshan compact ASCII SMS formatting across non-US locales and 160-char budget
 * - Low-battery hysteresis state machine (<=15% unplugged trigger, >25% reset)
 * - 60-second missed-call cooldown deduplication
 */
public class CoreLogicTest {

    private static int sPassed = 0;
    private static int sFailed = 0;

    public static void main(String[] args) {
        testPhoneNormalizationAndAuth();
        testCommandParser();
        testSmsFormatter();
        testBatteryAlertHysteresis();
        testCallCooldown();

        System.out.println("========================================");
        System.out.println("CoreLogicTest summary: " + sPassed + " passed, " + sFailed + " failed.");
        if (sFailed > 0) {
            System.exit(1);
        }
    }

    private static void testPhoneNormalizationAndAuth() {
        // Standard international vs local mobile match (last 10 digits)
        assertTrue("intl +98 matches local 0912",
                PhoneNumberUtils.isAuthorizedMatch("+989120001234", "09120001234"));
        assertTrue("local 0912 matches intl +98",
                PhoneNumberUtils.isAuthorizedMatch("09120001234", "+989120001234"));
        assertTrue("0098 matches formatted spaces/dashes",
                PhoneNumberUtils.isAuthorizedMatch("+98 912-000-1234", "00989120001234"));
        assertTrue("Persian digits normalized",
                PhoneNumberUtils.isAuthorizedMatch("\u06F0\u06F9\u06F1\u06F2\u06F0\u06F0\u06F0\u06F1\u06F2\u06F3\u06F4", "+989120001234"));

        // Different numbers rejected
        assertFalse("different subscriber rejected",
                PhoneNumberUtils.isAuthorizedMatch("+989120001234", "+989120001235"));
        assertFalse("empty master fail-closed",
                PhoneNumberUtils.isAuthorizedMatch("", "+989120001234"));
        assertFalse("null incoming fail-closed",
                PhoneNumberUtils.isAuthorizedMatch("+989120001234", null));
        assertFalse("shortcode rejected",
                PhoneNumberUtils.isAuthorizedMatch("+989120001234", "2000"));
        assertFalse("short master rejected",
                PhoneNumberUtils.isAuthorizedMatch("1234", "1234"));
        assertFalse("7-digit does not suffix-match 11-digit",
                PhoneNumberUtils.isAuthorizedMatch("20001234", "+989120001234"));

        assertEquals("normalizeLast10", "9120001234",
                PhoneNumberUtils.normalizeLast10("+98 912-000-1234"));
        assertEquals("sanitizeForSms keeps +", "+989120001234",
                PhoneNumberUtils.sanitizeForSms(" +98 912-000-1234 "));
        assertEquals("sanitizeForSms local", "09120001234",
                PhoneNumberUtils.sanitizeForSms("0912 000 1234"));
    }

    private static void testCommandParser() {
        CommandParser.ParsedCommand c;

        c = CommandParser.parse("g0");
        assertEquals("g0 type", CommandParser.TYPE_SINGLE_FIX, c.type);

        c = CommandParser.parse("  G0 \n");
        assertEquals("trimmed uppercase G0", CommandParser.TYPE_SINGLE_FIX, c.type);

        c = CommandParser.parse("g1");
        assertEquals("g1 type", CommandParser.TYPE_PERIODIC, c.type);
        assertEquals("g1 interval", 1, c.intervalMinutes);

        c = CommandParser.parse("  G15 ");
        assertEquals("G15 type", CommandParser.TYPE_PERIODIC, c.type);
        assertEquals("G15 interval", 15, c.intervalMinutes);

        c = CommandParser.parse("g1440");
        assertEquals("g1440 type", CommandParser.TYPE_PERIODIC, c.type);
        assertEquals("g1440 interval", 1440, c.intervalMinutes);

        c = CommandParser.parse("stop");
        assertEquals("stop type", CommandParser.TYPE_STOP, c.type);

        c = CommandParser.parse("  OFF ");
        assertEquals("OFF type", CommandParser.TYPE_STOP, c.type);

        // Invalid / non-command texts must return UNKNOWN so abortBroadcast is NOT called
        assertFalse("g1441 out of range", CommandParser.parse("g1441").isRecognized());
        assertFalse("g00 ambiguous rejected", CommandParser.parse("g00").isRecognized());
        assertFalse("g-5 rejected", CommandParser.parse("g-5").isRecognized());
        assertFalse("g alone rejected", CommandParser.parse("g").isRecognized());
        assertFalse("normal text rejected", CommandParser.parse("good morning").isRecognized());
        assertFalse("g5 with trailing text rejected", CommandParser.parse("g5 please").isRecognized());
        assertFalse("empty rejected", CommandParser.parse("   ").isRecognized());
        assertFalse("null rejected", CommandParser.parse(null).isRecognized());
    }

    private static void testSmsFormatter() {
        Locale originalLocale = Locale.getDefault();
        try {
            // Test under non-US locale (comma decimal separator + non-ASCII digits risk)
            Locale.setDefault(new Locale("fa", "IR"));

            String sms = SmsFormatter.formatLocationSms(
                    35.6891984, 51.3889736, 84, true, 12.5f, true, 14.4f, true,
                    SmsFormatter.SOURCE_GPS);
            assertEquals("exact Neshan format under fa_IR",
                    "https://nshn.ir/?lat=35.689198&lng=51.388974 Bat:84%(Chg) Spd:45 Acc:14m [GPS]",
                    sms);
            assertTrue("pure ASCII", SmsFormatter.isPurePrintableAscii(sms));
            assertTrue("<= 160 chars", sms.length() <= 160);

            Locale.setDefault(Locale.GERMANY);
            String netSms = SmsFormatter.formatLocationSms(
                    -33.868820, 151.209290, 19, false, 0.0f, false, 120.6f, true,
                    SmsFormatter.SOURCE_NET);
            assertEquals("exact Neshan format under de_DE",
                    "https://nshn.ir/?lat=-33.868820&lng=151.209290 Bat:19%(Dis) Spd:0 Acc:121m [NET]",
                    netSms);
            assertTrue("net pure ASCII", SmsFormatter.isPurePrintableAscii(netSms));

            String cachedSms = SmsFormatter.formatLocationSms(
                    51.507351, -0.127758, 100, true, 0.0f, false, 0.0f, false,
                    SmsFormatter.SOURCE_CACHED);
            assertEquals("cached unknown accuracy",
                    "https://nshn.ir/?lat=51.507351&lng=-0.127758 Bat:100%(Chg) Spd:0 Acc:?m [CACHED]",
                    cachedSms);

            String stopMsg = SmsFormatter.formatStopConfirmation();
            assertEquals("stop confirmation", "Tracking stopped", stopMsg);
            assertTrue("stop pure ASCII", SmsFormatter.isPurePrintableAscii(stopMsg));

            String lowBat = SmsFormatter.formatLowBatteryAlert(
                    14, false, true, 35.689198, 51.388974);
            assertTrue("low bat ASCII", SmsFormatter.isPurePrintableAscii(lowBat));
            assertTrue("low bat <= 160", lowBat.length() <= 160);
            assertTrue("low bat has link", lowBat.indexOf("https://nshn.ir/?lat=35.689198&lng=51.388974") >= 0);

            String noFix = SmsFormatter.formatNoFixSms(50, false);
            assertTrue("noFix pure ASCII", SmsFormatter.isPurePrintableAscii(noFix));
            assertTrue("noFix <= 160", noFix.length() <= 160);
        } finally {
            Locale.setDefault(originalLocale);
        }
    }

    private static void testBatteryAlertHysteresis() {
        // Above threshold: no alert
        BatteryAlertEvaluator.Evaluation e = BatteryAlertEvaluator.evaluate(20, true, 15, false);
        assertFalse("20% unplugged no alert", e.shouldSendAlert);
        assertFalse("latch stays false", e.nextAlertSentFlag);

        // At threshold while charging: no alert
        e = BatteryAlertEvaluator.evaluate(15, false, 15, false);
        assertFalse("15% charging no alert", e.shouldSendAlert);
        assertFalse("latch stays false while charging", e.nextAlertSentFlag);

        // At threshold while unplugged: alert triggers and latches
        e = BatteryAlertEvaluator.evaluate(15, true, 15, false);
        assertTrue("15% unplugged triggers alert", e.shouldSendAlert);
        assertTrue("latch becomes true", e.nextAlertSentFlag);

        // Still low while already alerted: no duplicate alert
        e = BatteryAlertEvaluator.evaluate(12, true, 15, true);
        assertFalse("12% already alerted no repeat", e.shouldSendAlert);
        assertTrue("latch remains true", e.nextAlertSentFlag);

        // Rises to 25% (not strictly above 25%): latch stays true
        e = BatteryAlertEvaluator.evaluate(25, false, 15, true);
        assertFalse("25% no alert", e.shouldSendAlert);
        assertTrue("latch stays true at 25%", e.nextAlertSentFlag);

        // Rises to 26% (> 25%): latch resets
        e = BatteryAlertEvaluator.evaluate(26, false, 15, true);
        assertFalse("26% no alert", e.shouldSendAlert);
        assertFalse("latch resets above 25%", e.nextAlertSentFlag);

        // Drops again to 14% unplugged after reset: alerts again
        e = BatteryAlertEvaluator.evaluate(14, true, 15, false);
        assertTrue("14% after reset triggers again", e.shouldSendAlert);
    }

    private static void testCallCooldown() {
        assertFalse("no prior trigger", CooldownGuard.isWithinCooldown(100000L, 0L, 60000L));
        assertTrue("10s later within 60s cooldown",
                CooldownGuard.isWithinCooldown(110000L, 100000L, 60000L));
        assertTrue("59.999s later within 60s cooldown",
                CooldownGuard.isWithinCooldown(159999L, 100000L, 60000L));
        assertFalse("60s later outside cooldown",
                CooldownGuard.isWithinCooldown(160000L, 100000L, 60000L));
        assertFalse("clock went backwards safely allowed",
                CooldownGuard.isWithinCooldown(90000L, 100000L, 60000L));
    }

    private static void assertTrue(String name, boolean condition) {
        if (condition) {
            sPassed++;
        } else {
            sFailed++;
            System.err.println("FAIL: " + name);
        }
    }

    private static void assertFalse(String name, boolean condition) {
        assertTrue(name, !condition);
    }

    private static void assertEquals(String name, Object expected, Object actual) {
        boolean eq = (expected == null) ? (actual == null) : expected.equals(actual);
        if (eq) {
            sPassed++;
        } else {
            sFailed++;
            System.err.println("FAIL: " + name + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }

    private static void assertEquals(String name, int expected, int actual) {
        if (expected == actual) {
            sPassed++;
        } else {
            sFailed++;
            System.err.println("FAIL: " + name + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }
}
