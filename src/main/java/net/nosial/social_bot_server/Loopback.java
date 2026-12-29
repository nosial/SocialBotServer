package net.nosial.social_bot_server;

import net.nosial.socialbox.Protocol;
import net.nosial.socialbox.client.classes.ServerResolver;
import net.nosial.socialbox.client.enums.DnsSecurity;
import net.nosial.socialbox.client.interfaces.DnsResolverInterface;
import net.nosial.socialbox.client.objects.DnsAnswer;
import net.nosial.socialbox.objects.server.DnsRecord;
import net.nosial.socialbox.objects.server.HostKeyFingerprint;
import net.nosial.socialbox.server.classes.Configuration;
import net.nosial.socialbox.server.classes.Federation;
import net.nosial.socialbox.server.classes.OutboundGuard;
import net.nosial.socialbox.server.classes.ServerIdentity;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;

final class Loopback implements DnsResolverInterface
{
    private ServerResolver resolver;

    /**
     * Returns a resolver for one bot. Bots share none, because a key file brings host keys to trust.
     *
     * @return The resolver.
     */
    static ServerResolver resolver()
    {
        Loopback loopback = new Loopback();
        loopback.resolver = new ServerResolver(loopback);
        return loopback.resolver;
    }

    @Override
    public List<String> resolveTxt(String name)
    {
        return List.of(record(name.substring(Protocol.DNS_PREFIX.length())).toString());
    }

    @Override
    public DnsAnswer resolveSigned(String name)
    {
        String domain = name.substring(Protocol.DNS_PREFIX.length());
        DnsRecord record = record(domain);
        DnsSecurity security = Federation.getResolver().getDnsSecurity(domain);
        return new DnsAnswer(List.of(record.toString()), !agrees(domain, record) ? DnsSecurity.BOGUS : security == null ? DnsSecurity.UNCHECKED : security);
    }

    /**
     * Returns whether a record names a host key this server pinned for the domain, if it pinned any. The server's
     * resolver leaves that to its handshakes, and a bot's has nothing pinned to compare the record with.
     *
     * @param domain The domain.
     * @param record The domain's record.
     * @return True if it names one, or none is pinned.
     */
    private static boolean agrees(String domain, DnsRecord record)
    {
        List<HostKeyFingerprint> pinned = domain.equals(ServerIdentity.getDomain()) ? List.of() : Federation.getResolver().getHostKeyStore().getPinnedKeys(domain);
        return pinned.isEmpty() || pinned.stream().anyMatch(pin -> record.keys().stream().anyMatch(key -> Arrays.equals(pin.fingerprint(), key.fingerprint())));
    }

    /**
     * Returns the record of a domain, which for this server leads to its own machine.
     *
     * @param domain The domain.
     * @return The record.
     * @throws net.nosial.socialbox.exceptions.SocialboxException With FORBIDDEN if the domain leads to an internal
     * address, or if it has no valid record.
     * @throws net.nosial.socialbox.exceptions.VerificationException With DNS_MISMATCH if nothing is pinned
     * for the domain and its DNSSEC signatures do not fit.
     */
    private DnsRecord record(String domain)
    {
        if(domain.equals(ServerIdentity.getDomain()))
        {
            // Plain, since it never leaves the machine and Socialbox seals every envelope itself
            DnsRecord own = ServerIdentity.getDnsRecord();
            return new DnsRecord(address(Configuration.getTransportConfiguration().bindAddress()), Configuration.getTransportConfiguration().port(), false,
                    own.crypto(), own.keys());
        }

        DnsRecord record = Federation.getResolver().resolveRecord(domain);
        OutboundGuard.requirePublic(record.host());
        this.resolver.addAccepted(domain, Federation.getResolver().getHostKeyStore().getPinnedKeys(domain));
        return record;
    }

    /**
     * Returns the address at which this machine reaches the server.
     *
     * @param bound The address the server is bound to, null or blank for all.
     * @return The address, the loopback address if the server is bound to all.
     */
    private static String address(String bound)
    {
        try
        {
            return bound == null || bound.isBlank() || InetAddress.getByName(bound).isAnyLocalAddress() ? "127.0.0.1" : bound;
        }
        catch(UnknownHostException e)
        {
            return bound;
        }
    }
}
