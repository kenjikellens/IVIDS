package com.kenjigames.ivids;

import org.junit.Test;

import java.net.InetAddress;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests verifying SSRF IP filtering rules inside AndroidStreamProxy across IPv4, LAN IPTV,
 * IPv6 unique-local/site-local ranges, and IPv4-mapped IPv6 bypass addresses.
 */
public class AndroidStreamProxySecurityTest {

    /**
     * Verifies that public internet and IPv4 LAN IPTV addresses are permitted while
     * loopback, unspecified, link-local, CGNAT, and private IPv6 ranges are rejected.
     */
    @Test
    public void isSafeIpAddress_blocksSsrfAndAllowsPublicOrLanIpv4() throws Exception {
        assertTrue(AndroidStreamProxy.isSafeIpAddress(InetAddress.getByName("1.1.1.1")));
        assertTrue(AndroidStreamProxy.isSafeIpAddress(InetAddress.getByName("192.168.1.50")));
        assertTrue(AndroidStreamProxy.isSafeIpAddress(InetAddress.getByName("10.0.0.12")));
        assertTrue(AndroidStreamProxy.isSafeIpAddress(InetAddress.getByName("2606:4700:4700::1111")));

        assertFalse(AndroidStreamProxy.isSafeIpAddress(InetAddress.getByName("127.0.0.1")));
        assertFalse(AndroidStreamProxy.isSafeIpAddress(InetAddress.getByName("0.0.0.0")));
        assertFalse(AndroidStreamProxy.isSafeIpAddress(InetAddress.getByName("169.254.169.254")));
        assertFalse(AndroidStreamProxy.isSafeIpAddress(InetAddress.getByName("100.64.0.1")));
        assertFalse(AndroidStreamProxy.isSafeIpAddress(InetAddress.getByName("::1")));
        assertFalse(AndroidStreamProxy.isSafeIpAddress(InetAddress.getByName("fc00::1")));
        assertFalse(AndroidStreamProxy.isSafeIpAddress(InetAddress.getByName("fd12:3456:789a::1")));
        assertFalse(AndroidStreamProxy.isSafeIpAddress(InetAddress.getByName("fec0::1")));
        assertFalse(AndroidStreamProxy.isSafeIpAddress(InetAddress.getByAddress(
                new byte[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0, (byte) 0xFF, (byte) 0xFF, 127, 0, 0, 1}
        )));
        assertFalse(AndroidStreamProxy.isSafeIpAddress(InetAddress.getByAddress(
                new byte[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0, (byte) 0xFF, (byte) 0xFF, (byte) 169, (byte) 254, (byte) 169, (byte) 254}
        )));
    }
}
