package com.ex2tools.iv.car;

/**
 * Builds the shell script behind the TTL 65 setting.
 *
 * <p>TTL/Hop Limit 65 is set only on traffic that can leave through the
 * carrier. Link-local and multicast traffic keeps its own value: IPv6 Neighbor
 * Discovery must arrive with Hop Limit 255 (RFC 4861) and mDNS is sent with
 * 255 (RFC 6762). Rewriting them breaks the IPv6 link that wired CarPlay builds
 * over USB.
 *
 * <p>The rules live in their own chain, {@code EX2TTL}, reached by one jump from
 * mangle POSTROUTING, so turning the setting off removes everything we added and
 * nothing else. The unfiltered rules written by 2.4.0 and earlier are removed
 * as well.
 *
 * <p>Pure Java with no Android dependencies, so the script can be generated and
 * checked off the device.
 */
public final class Ttl65Script {

    public static final String OK = "TTL_OK";
    public static final String CHAIN = "EX2TTL";

    private Ttl65Script() {
    }

    public static String build(boolean enable) {
        StringBuilder sh = new StringBuilder();
        // Wait for the xtables lock, but never forever: "-w 5" (iptables 1.6+), else
        // plain -w (1.4.20+), else nothing. The Java side also kills the run at 45 s.
        line(sh, "W4=; if iptables -w 5 -t mangle -S POSTROUTING >/dev/null 2>&1; then W4='-w 5';"
                + " elif iptables -w -t mangle -S POSTROUTING >/dev/null 2>&1; then W4=-w; fi");
        line(sh, "W6=; if ip6tables -w 5 -t mangle -S POSTROUTING >/dev/null 2>&1; then W6='-w 5';"
                + " elif ip6tables -w -t mangle -S POSTROUTING >/dev/null 2>&1; then W6=-w; fi");
        line(sh, "t4() { iptables $W4 -t mangle \"$@\"; }");
        line(sh, "t6() { ip6tables $W6 -t mangle \"$@\"; }");
        // Repeat a delete until it fails; bounded so a broken iptables cannot loop forever.
        line(sh, "drain() { n=0; while [ $n -lt 50 ] && \"$@\" 2>/dev/null; do n=$((n+1)); done; }");

        // Removes the legacy unfiltered rules, our jumps and our chain.
        line(sh, "clean() {");
        line(sh, "drain t4 -D POSTROUTING -j TTL --ttl-set 65");
        line(sh, "drain t6 -D POSTROUTING -j HL --hl-set 65");
        line(sh, "drain t4 -D POSTROUTING -j " + CHAIN);
        line(sh, "drain t6 -D POSTROUTING -j " + CHAIN);
        line(sh, "t4 -F " + CHAIN + " 2>/dev/null; t4 -X " + CHAIN + " 2>/dev/null");
        line(sh, "t6 -F " + CHAIN + " 2>/dev/null; t6 -X " + CHAIN + " 2>/dev/null");
        line(sh, "}");
        // Verify only what this setting owns; rules of other tools are not counted.
        line(sh, "verify() {");
        line(sh, "J4=$(t4 -S POSTROUTING 2>/dev/null | grep -c -e '-j " + CHAIN + "')");
        line(sh, "J6=$(t6 -S POSTROUTING 2>/dev/null | grep -c -e '-j " + CHAIN + "')");
        line(sh, "R4=$(t4 -S " + CHAIN + " 2>/dev/null | grep -c -e 'ttl-set 65')");
        line(sh, "R6=$(t6 -S " + CHAIN + " 2>/dev/null | grep -c -e 'hl-set 65')");
        line(sh, "C4=0; t4 -S " + CHAIN + " >/dev/null 2>&1 && C4=1");
        line(sh, "C6=0; t6 -S " + CHAIN + " >/dev/null 2>&1 && C6=1");
        line(sh, "L4=$(t4 -S POSTROUTING 2>/dev/null | grep -cx -e '-A POSTROUTING -j TTL --ttl-set 65')");
        line(sh, "L6=$(t6 -S POSTROUTING 2>/dev/null | grep -cx -e '-A POSTROUTING -j HL --hl-set 65')");
        // Exemptions that must exist: the 3 IPv4 RETURNs and the IPv6 link-local and
        // multicast RETURNs, which cover all of CarPlay's link. The NDP type rules
        // only add NDP to global addresses, so they are reported but not required.
        line(sh, "E4=$(t4 -S " + CHAIN + " 2>/dev/null | grep -c -e '-j RETURN')");
        line(sh, "E6=$(t6 -S " + CHAIN + " 2>/dev/null | grep -c -e 'fe80::/10 -j RETURN' -e 'ff00::/8 -j RETURN')");
        line(sh, "N6=$(t6 -S " + CHAIN + " 2>/dev/null | grep -c -e 'icmpv6-type')");
        line(sh, "echo \"TTL_J=${J4:-0}/${J6:-0} TTL_R=${R4:-0}/${R6:-0} TTL_EXEMPT=${E4:-0}/${E6:-0}"
                + " TTL_NDP=${N6:-0} TTL_CHAIN=$C4/$C6 TTL_LEGACY=${L4:-0}/${L6:-0}"
                + " TTL_WAIT=${W4:-no}/${W6:-no}\"");
        line(sh, "}");
        // The rules are exactly what enabling should leave behind.
        line(sh, "intact() {");
        line(sh, "[ \"${J4:-0}\" -eq 1 ] && [ \"${J6:-0}\" -eq 1 ]"
                + " && [ \"${R4:-0}\" -eq 1 ] && [ \"${R6:-0}\" -eq 1 ]"
                + " && [ \"${E4:-0}\" -eq 3 ] && [ \"${E6:-0}\" -eq 2 ]"
                + " && [ \"${L4:-0}\" -eq 0 ] && [ \"${L6:-0}\" -eq 0 ]");
        line(sh, "}");

        if (enable) {
            // The rules survive sleep, but every wake repeats the boot broadcasts and
            // ends up here. Rebuilding intact rules would let traffic out with its own
            // TTL for a moment, so leave them alone.
            line(sh, "verify");
            line(sh, "if intact; then echo TTL_KEPT; echo " + OK + "; else");
        }
        // Otherwise always start clean.
        line(sh, "clean");

        if (enable) {
            // IPv4: multicast (mDNS 224.0.0.251), link-local and broadcast stay untouched.
            line(sh, "t4 -N " + CHAIN + " 2>&1");
            line(sh, "t4 -A " + CHAIN + " -d 224.0.0.0/4 -j RETURN 2>&1");
            line(sh, "t4 -A " + CHAIN + " -d 169.254.0.0/16 -j RETURN 2>&1");
            line(sh, "t4 -A " + CHAIN + " -d 255.255.255.255/32 -j RETURN 2>&1");
            line(sh, "t4 -A " + CHAIN + " -j TTL --ttl-set 65 2>&1");

            // IPv6: link-local, multicast (NDP, MLD, mDNS ff02::fb) and every
            // Neighbor Discovery message, which may also go to a global address.
            line(sh, "t6 -N " + CHAIN + " 2>&1");
            line(sh, "t6 -A " + CHAIN + " -d fe80::/10 -j RETURN 2>&1");
            line(sh, "t6 -A " + CHAIN + " -d ff00::/8 -j RETURN 2>&1");
            line(sh, "for t in 133 134 135 136 137; do "
                    + "t6 -A " + CHAIN + " -p icmpv6 --icmpv6-type $t -j RETURN 2>/dev/null"
                    + " || t6 -A " + CHAIN + " -p 58 -m icmp6 --icmpv6-type $t -j RETURN 2>/dev/null"
                    + " || echo TTL_NDP_WARN=$t; done");
            line(sh, "t6 -A " + CHAIN + " -j HL --hl-set 65 2>&1");

            // Jump in last, so a half-built chain is never live.
            line(sh, "t4 -A POSTROUTING -j " + CHAIN + " 2>&1");
            line(sh, "t6 -A POSTROUTING -j " + CHAIN + " 2>&1");
        }

        line(sh, "verify");
        if (enable) {
            line(sh, "if intact; then echo " + OK + ";");
            // Never leave half-applied rules live while the switch shows "off".
            line(sh, "else echo TTL_ROLLBACK; clean; verify; echo TTL_FAIL; fi");
            line(sh, "fi");
        } else {
            line(sh, "if [ \"${J4:-0}\" -eq 0 ] && [ \"${J6:-0}\" -eq 0 ]"
                    + " && [ \"$C4\" -eq 0 ] && [ \"$C6\" -eq 0 ]"
                    + " && [ \"${L4:-0}\" -eq 0 ] && [ \"${L6:-0}\" -eq 0 ];"
                    + " then echo " + OK + "; else echo TTL_FAIL; fi");
        }
        return sh.toString();
    }

    private static void line(StringBuilder sh, String s) {
        sh.append(s).append('\n');
    }
}
