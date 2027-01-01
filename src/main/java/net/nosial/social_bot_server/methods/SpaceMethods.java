package net.nosial.social_bot_server.methods;

import net.nosial.social_bot_server.ApiMethod;
import net.nosial.socialbox.client.SocialboxClient;
import net.nosial.socialbox.client.abstracts.AbstractSpaceMethods;
import net.nosial.socialbox.enums.StandardError;
import net.nosial.socialbox.enums.spaces.SpacePermission;
import net.nosial.socialbox.enums.spaces.SpaceRole;
import net.nosial.socialbox.exceptions.SocialboxException;
import net.nosial.socialbox.interfaces.SpaceAddressInterface;
import net.nosial.socialbox.objects.addresses.PeerAddress;

import java.util.function.Function;

/**
 * The administration that group chats and boards share, with one instance for each.
 *
 * @param <A> The space's address.
 */
public final class SpaceMethods<A extends SpaceAddressInterface>
{
    private final String parameter;
    private final Class<A> type;
    private final Function<SocialboxClient, AbstractSpaceMethods<A, ?, ?, ?>> spaces;

    /**
     * Creates the methods for one kind of space.
     *
     * @param parameter The parameter that names the space.
     * @param type The type of its address.
     * @param spaces Returns the methods of the kind of space from a client.
     */
    public SpaceMethods(String parameter, Class<A> type, Function<SocialboxClient, AbstractSpaceMethods<A, ?, ?, ?>> spaces)
    {
        this.parameter = parameter;
        this.type = type;
        this.spaces = spaces;
    }

    /**
     * Bans an account.
     *
     * @param call The call.
     * @return True.
     */
    @ApiMethod("Ban")
    boolean ban(BotMethod.Call call)
    {
        this.spaces(call).ban(this.space(call), account(call), until(call));
        return true;
    }

    /**
     * Lifts a ban.
     *
     * @param call The call.
     * @return True.
     */
    @ApiMethod("Unban")
    boolean unban(BotMethod.Call call)
    {
        this.spaces(call).unban(this.space(call), account(call));
        return true;
    }

    /**
     * Mutes an account.
     *
     * @param call The call.
     * @return True.
     */
    @ApiMethod("Mute")
    boolean mute(BotMethod.Call call)
    {
        this.spaces(call).mute(this.space(call), account(call), until(call));
        return true;
    }

    /**
     * Lifts a mute.
     *
     * @param call The call.
     * @return True.
     */
    @ApiMethod("Unmute")
    boolean unmute(BotMethod.Call call)
    {
        this.spaces(call).unmute(this.space(call), account(call));
        return true;
    }

    /**
     * Removes an account, which can come back.
     *
     * @param call The call.
     * @return True.
     */
    @ApiMethod("RemoveMember")
    boolean removeMember(BotMethod.Call call)
    {
        this.spaces(call).removeMember(this.space(call), account(call), false);
        return true;
    }

    /**
     * Withdraws an invitation that was not accepted yet.
     *
     * @param call The call.
     * @return True.
     */
    @ApiMethod("WithdrawInvite")
    boolean withdrawInvite(BotMethod.Call call)
    {
        this.spaces(call).withdrawInvite(this.space(call), account(call));
        return true;
    }

    /**
     * Changes the role of an account.
     *
     * @param call The call.
     * @return True.
     */
    @ApiMethod("SetRole")
    boolean setRole(BotMethod.Call call)
    {
        this.spaces(call).setRole(this.space(call), account(call), call.parameters().require("role", SpaceRole.class),
                call.parameters().has("permissions") ? call.parameters().list("permissions", SpacePermission.class) : null);
        return true;
    }

    /**
     * Returns the methods of the kind of space of the bot's client.
     *
     * @param call The call.
     * @return The methods.
     */
    private AbstractSpaceMethods<A, ?, ?, ?> spaces(BotMethod.Call call)
    {
        return this.spaces.apply(call.client());
    }

    /**
     * Returns the space a call names.
     *
     * @param call The call.
     * @return The space.
     * @throws SocialboxException With BAD_REQUEST if it is missing, malformed or private.
     */
    private A space(BotMethod.Call call)
    {
        A space = call.parameters().require(this.parameter, this.type);
        if(space.isPrivate())
        {
            throw new SocialboxException(StandardError.BAD_REQUEST, "Bots take part in public spaces only");
        }

        return space;
    }

    /**
     * Returns the {@code account} parameter.
     *
     * @param call The call.
     * @return The account.
     * @throws SocialboxException With BAD_REQUEST if it is missing or malformed.
     */
    private static PeerAddress account(BotMethod.Call call)
    {
        return call.parameters().require("account", PeerAddress.class);
    }

    /**
     * Returns the {@code until} parameter.
     *
     * @param call The call.
     * @return The time in milliseconds, 0 for good.
     * @throws SocialboxException With BAD_REQUEST if it is malformed.
     */
    private static long until(BotMethod.Call call)
    {
        return call.parameters().get("until", Long.class, 0L);
    }
}
