package org.gingerbread.cartracker;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Zero-dependency standalone JVM unit test suite verifying all pure-Java core logic:
 * - Phone number last-10-digits normalization, multi-number authorization, deduplication,
 *   newline serialization, and legacy v1.0.0 single-number migration
 * - Updated v1.1.0 SMS command parsing (g0 stop, g1 one-shot, g2..g1440 periodic)
 * - Neshan compact ASCII SMS formatting across non-US locales and 160-char budget
 * - Low-battery hysteresis state machine (<=15% unplugged trigger, >25% reset)
 * - 60-second missed-call cooldown deduplication
 */
public class CoreLogicTest {

    private static int sPassed = 0;
    private static int sFailed = 0;

    public static void main(String[] args) {
        testPhoneNormalizationAndSingleAuth();
        testMultiNumberAuthorizationAndMigration();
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

    private static void testPhoneNormalizationAndSingleAuth() {
        assertTrue("intl +98 matches local 0912",
                PhoneNumberUtils.isAuthorizedMatch("+989120001234", "09120001234"));
        assertTrue("local 0912 matches intl +98",
                PhoneNumberUtils.isAuthorizedMatch("09120001234", "+989120001234"));
        assertTrue("0098 matches formatted spaces/dashes",
                PhoneNumberUtils.isAuthorizedMatch("+98 912-000-1234", "00989120001234"));
        assertTrue("Persian digits normalized",
                PhoneNumberUtils.isAuthorizedMatch(
                        "\u06F0\u06F9\u06F1\u06F2\u06F0\u06F0\u06F0\u06F1\u06F2\u06F3\u06F4",
                        "+989120001234"));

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

    private static void testMultiNumberAuthorizationAndMigration() {
        List<String> saved = Arrays.asList(
                "+989120001111",
                "09120002222",
                "+15550003333",
                "+447700900444");

        // Any saved number matches (last 10 digits)
        assertTrue("matches first saved via local format",
                PhoneNumberUtils.isAuthorizedAny(saved, "09120001111"));
        assertTrue("matches second saved via +98 format",
                PhoneNumberUtils.isAuthorizedAny(saved, "+989120002222"));
        assertTrue("matches third saved US format",
                PhoneNumberUtils.isAuthorizedAny(saved, "555-000-3333"));
        assertTrue("matches fourth saved UK format",
                PhoneNumberUtils.isAuthorizedAny(saved, "07700900444"));

        assertEquals("findMatching returns exact saved entry",
                "09120002222",
                PhoneNumberUtils.findMatchingAuthorizedNumber(saved, "+989120002222"));

        // Direct reply routing prefers sanitized requesting number
        assertEquals("reply destination uses requesting sender",
                "+989120002222",
                PhoneNumberUtils.resolveReplyDestination("+98 912-000-2222", "09120002222"));
        assertEquals("reply destination falls back to saved if incoming invalid",
                "09120002222",
                PhoneNumberUtils.resolveReplyDestination("", "09120002222"));

        // Unauthorized and empty-list fail-closed checks
        assertFalse("unauthorized number rejected",
                PhoneNumberUtils.isAuthorizedAny(saved, "+989120009999"));
        assertFalse("empty list fails closed",
                PhoneNumberUtils.isAuthorizedAny(Collections.<String>emptyList(), "+989120001111"));
        assertFalse("null list fails closed",
                PhoneNumberUtils.isAuthorizedAny(null, "+989120001111"));
        assertTrue("equivalent number detected as duplicate",
                PhoneNumberUtils.containsEquivalentNumber(saved, "00989120001111"));

        // Serialization & deserialization with deduplication
        String encoded = PhoneNumberUtils.serializeNumberList(saved);
        List<String> decoded = PhoneNumberUtils.deserializeNumberList(encoded);
        assertEquals("roundtrip count", 4, decoded.size());
        assertEquals("roundtrip item 0", "+989120001111", decoded.get(0));
        assertEquals("roundtrip item 3", "+447700900444", decoded.get(3));

        List<String> deduped = PhoneNumberUtils.deserializeNumberList(
                "+989120001111\n\n09120001111\ninvalid\n+15550003333\n");
        assertEquals("deserializer deduplicates and filters junk", 2, deduped.size());
        assertEquals("dedup item 0", "+989120001111", deduped.get(0));
        assertEquals("dedup item 1", "+15550003333", deduped.get(1));

        // Legacy v1.0.0 single master_number auto-migration
        List<String> migrated = PhoneNumberUtils.migrateOrDeserializeNumbers(
                false, "", "+98 912-000-5555");
        assertEquals("migrated legacy single number count", 1, migrated.size());
        assertEquals("migrated legacy value sanitized", "+989120005555", migrated.get(0));

        // When new list key already exists and is empty, legacy value must NOT resurrect
        List<String> emptied = PhoneNumberUtils.migrateOrDeserializeNumbers(
                true, "", "+989120005555");
        assertEquals("emptied new list does not resurrect legacy", 0, emptied.size());

        // When new list key exists with multiple entries, use them directly
        List<String> existingList = PhoneNumberUtils.migrateOrDeserializeNumbers(
                true, "+989120001111\n+989120002222", "+989120009999");
        assertEquals("existing list takes precedence", 2, existingList.size());
    }

    private static void testCommandParser() {
        CommandParser.ParsedCommand c;

        // g0 -> STOP automatic periodic tracking (no GPS fix)
        c = CommandParser.parse("g0");
        assertEquals("g0 type STOP", CommandParser.TYPE_STOP, c.type);

        c = CommandParser.parse("  G0 \n");
        assertEquals("trimmed uppercase G0 type STOP", CommandParser.TYPE_STOP, c.type);

        // g1 -> ONE-SHOT fix only (does not start or stop periodic tracking)
        c = CommandParser.parse("g1");
        assertEquals("g1 type SINGLE_FIX", CommandParser.TYPE_SINGLE_FIX, c.type);

        c = CommandParser.parse("  G1 ");
        assertEquals("trimmed uppercase G1 type SINGLE_FIX", CommandParser.TYPE_SINGLE_FIX, c.type);

        // g2..g1440 -> immediate fix + periodic every N minutes
        c = CommandParser.parse("g2");
        assertEquals("g2 type PERIODIC", CommandParser.TYPE_PERIODIC, c.type);
        assertEquals("g2 interval", 2, c.intervalMinutes);

        c = CommandParser.parse("  G15 ");
        assertEquals("G15 type PERIODIC", CommandParser.TYPE_PERIODIC, c.type);
        assertEquals("G15 interval", 15, c.intervalMinutes);

        c = CommandParser.parse("g60");
        assertEquals("g60 type PERIODIC", CommandParser.TYPE_PERIODIC, c.type);
        assertEquals("g60 interval", 60, c.intervalMinutes);

        c = CommandParser.parse("g1440");
        assertEquals("g1440 type PERIODIC", CommandParser.TYPE_PERIODIC, c.type);
        assertEquals("g1440 interval", 1440, c.intervalMinutes);

        // Invalid / non-command texts must return UNKNOWN so abortBroadcast is NOT called
        assertFalse("g1441 out of range", CommandParser.parse("g1441").isRecognized());
        assertFalse("g00 leading zero rejected", CommandParser.parse("g00").isRecognized());
        assertFalse("g01 leading zero rejected", CommandParser.parse("g01").isRecognized());
        assertFalse("g05 leading zero rejected", CommandParser.parse("g05").isRecognized());
        assertFalse("g-5 rejected", CommandParser.parse("g-5").isRecognized());
        assertFalse("g alone rejected", CommandParser.parse("g").isRecognized());
        assertFalse("legacy stop no longer command", CommandParser.parse("stop").isRecognized());
        assertFalse("legacy off no longer command", CommandParser.parse("off").isRecognized());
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
            assertEquals("v1.1.0 g0 stop confirmation", "Auto tracking stopped", stopMsg);
            assertTrue("stop pure ASCII", SmsFormatter.isPurePrintableAscii(stopMsg));

            String lowBat = SmsFormatter.formatLowBatteryAlert(
                    14, false, true, 35.689198, 51.388974);
            assertTrue("low bat ASCII", SmsFormatter.isPurePrintableAscii(lowBat));
            assertTrue("low bat <= 160", lowBat.length() <= 160);
            assertTrue("low bat has link",
                    lowBat.indexOf("https://nshn.ir/?lat=35.689198&lng=51.388974") >= 0);

            String noFix = SmsFormatter.formatNoFixSms(50, false);
            assertTrue("noFix pure ASCII", SmsFormatter.isPurePrintableAscii(noFix));
            assertTrue("noFix <= 160", noFix.length() <= 160);
        } finally {
            Locale.setDefault(originalLocale);
        }
    }

    private static void testBatteryAlertHysteresis() {
        BatteryAlertEvaluator.Evaluation e = BatteryAlertEvaluator.evaluate(20, true, 15, false);
        assertFalse("20% unplugged no alert", e.shouldSendAlert);
        assertFalse("latch stays false", e.nextAlertSentFlag);

        e = BatteryAlertEvaluator.evaluate(15, false, 15, false);
        assertFalse("15% charging no alert", e.shouldSendAlert);
        assertFalse("latch stays false while charging", e.nextAlertSentFlag);

        e = BatteryAlertEvaluator.evaluate(15, true, 15, false);
        assertTrue("15% unplugged triggers alert", e.shouldSendAlert);
        assertTrue("latch becomes true", e.nextAlertSentFlag);

        e = BatteryAlertEvaluator.evaluate(12, true, 15, true);
        assertFalse("12% already alerted no repeat", e.shouldSendAlert);
        assertTrue("latch remains true", e.nextAlertSentFlag);

        e = BatteryAlertEvaluator.evaluate(25, false, 15, true);
        assertFalse("25% no alert", e.shouldSendAlert);
        assertTrue("latch stays true at 25%", e.nextAlertSentFlag);

        e = BatteryAlertEvaluator.evaluate(26, false, 15, true);
        assertFalse("26% no alert", e.shouldSendAlert);
        assertFalse("latch resets above 25%", e.nextAlertSentFlag);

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
