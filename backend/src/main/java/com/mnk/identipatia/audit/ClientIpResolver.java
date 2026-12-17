package com.mnk.identipatia.audit;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

/** X-Forwarded-For is considered only when the unmodified transport peer is allowlisted. */
public final class ClientIpResolver {
    private static final int MAX_HOPS = 16;
    private static final int MAX_HEADER_LENGTH = 1024;
    private final List<Network> trustedProxies;

    public ClientIpResolver(List<String> trustedNetworks) {
        if (trustedNetworks == null) {
            throw new AuditContextException("Trusted proxy policy is required");
        }
        this.trustedProxies = trustedNetworks.stream().map(Network::parse).toList();
    }

    /** headers contains every received X-Forwarded-For field, not a merged/rewritten value. */
    public String resolve(String transportPeer, List<String> headers) {
        InetAddress peer = parseIp(transportPeer);
        if (!isTrusted(peer)) {
            return peer.getHostAddress();
        }
        if (headers == null || headers.size() != 1 || headers.get(0) == null
                || headers.get(0).length() > MAX_HEADER_LENGTH) {
            throw new AuditContextException("Audit client IP is undetermined");
        }
        String[] hops = headers.get(0).split(",", -1);
        if (hops.length == 0 || hops.length > MAX_HOPS) {
            throw new AuditContextException("Audit proxy chain is invalid");
        }
        List<InetAddress> chain = new ArrayList<>(hops.length);
        for (String hop : hops) {
            chain.add(parseIp(hop.strip()));
        }
        for (int i = chain.size() - 1; i >= 0; i--) {
            InetAddress candidate = chain.get(i);
            if (!isTrusted(candidate)) {
                return candidate.getHostAddress();
            }
        }
        throw new AuditContextException("Audit client IP is undetermined");
    }

    public static String canonicalIp(String ip) {
        return parseIp(ip).getHostAddress();
    }

    private boolean isTrusted(InetAddress ip) {
        return trustedProxies.stream().anyMatch(network -> network.contains(ip));
    }

    private static InetAddress parseIp(String input) {
        if (input == null || input.isBlank() || !input.equals(input.strip())) {
            throw new AuditContextException("Audit IP is invalid");
        }
        try {
            if (input.contains(":")) {
                if (!input.matches("[0-9A-Fa-f:.]+") || input.length() > 45) {
                    throw new AuditContextException("Audit IP is invalid");
                }
                InetAddress address = InetAddress.getByName(input);
                if (!(address instanceof Inet6Address) || address.isAnyLocalAddress()
                        || address.isMulticastAddress()) {
                    throw new AuditContextException("Audit IP is invalid");
                }
                return address;
            }
            String[] parts = input.split("\\.", -1);
            if (parts.length != 4) {
                throw new AuditContextException("Audit IP is invalid");
            }
            byte[] bytes = new byte[4];
            for (int i = 0; i < 4; i++) {
                if (!parts[i].matches("0|[1-9][0-9]{0,2}")) {
                    throw new AuditContextException("Audit IP is invalid");
                }
                int octet = Integer.parseInt(parts[i]);
                if (octet > 255) {
                    throw new AuditContextException("Audit IP is invalid");
                }
                bytes[i] = (byte) octet;
            }
            InetAddress address = InetAddress.getByAddress(bytes);
            if (address.isAnyLocalAddress() || address.isMulticastAddress()) {
                throw new AuditContextException("Audit IP is invalid");
            }
            return address;
        } catch (UnknownHostException | NumberFormatException ex) {
            throw new AuditContextException("Audit IP is invalid");
        }
    }

    private record Network(byte[] address, int prefix) {
        static Network parse(String cidr) {
            if (cidr == null) {
                throw new AuditContextException("Trusted proxy network is invalid");
            }
            String[] parts = cidr.split("/", -1);
            if (parts.length != 2 || !parts[1].matches("0|[1-9][0-9]*")) {
                throw new AuditContextException("Trusted proxy network is invalid");
            }
            byte[] address = parseIp(parts[0]).getAddress();
            try {
                int prefix = Integer.parseInt(parts[1]);
                if (prefix < 0 || prefix > address.length * 8) {
                    throw new AuditContextException("Trusted proxy network is invalid");
                }
                return new Network(address, prefix);
            } catch (NumberFormatException ex) {
                throw new AuditContextException("Trusted proxy network is invalid");
            }
        }

        boolean contains(InetAddress candidate) {
            byte[] bytes = candidate.getAddress();
            if (bytes.length != address.length) {
                return false;
            }
            int whole = prefix / 8;
            for (int i = 0; i < whole; i++) {
                if (bytes[i] != address[i]) {
                    return false;
                }
            }
            int remaining = prefix % 8;
            return remaining == 0 || ((bytes[whole] ^ address[whole]) & (0xff << (8 - remaining))) == 0;
        }
    }
}
