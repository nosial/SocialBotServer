package net.nosial.social_bot_server.methods;

import net.nosial.social_bot_server.ApiMethod;
import net.nosial.socialbox.enums.PrivacyState;
import net.nosial.socialbox.enums.InformationFieldName;
import net.nosial.socialbox.enums.contacts.TrustScope;
import net.nosial.socialbox.enums.spaces.SpacePermission;
import net.nosial.socialbox.objects.addresses.PeerAddress;
import net.nosial.socialbox.objects.bots.BotCommand;
import net.nosial.socialbox.objects.bots.BotRequirements;

public final class AccountMethods
{
    /**
     * Returns the bot's own account.
     *
     * @param call The call.
     * @return The account.
     */
    @ApiMethod("accountsGetSelf")
    static Object getSelf(BotMethod.Call call)
    {
        return call.client().getSelf();
    }

    /**
     * Looks up an account or another bot.
     *
     * @param call The call.
     * @return The account, with the information the bot may see.
     */
    @ApiMethod("peersResolve")
    static Object resolvePeer(BotMethod.Call call)
    {
        return call.client().resolvePeer(peer(call));
    }

    /**
     * Returns whether an account trusts the bot with a scope.
     *
     * @param call The call.
     * @return True if it does.
     */
    @ApiMethod("contactsIsTrustedBy")
    static Object isTrustedBy(BotMethod.Call call)
    {
        return call.client().contacts().mayActOn(peer(call), call.parameters().get("scope", TrustScope.class, TrustScope.CONTACT));
    }

    /**
     * Blocks an account.
     *
     * @param call The call.
     * @return True.
     */
    @ApiMethod("contactsBlock")
    static boolean block(BotMethod.Call call)
    {
        call.client().contacts().block(peer(call));
        return true;
    }

    /**
     * Unblocks an account.
     *
     * @param call The call.
     * @return True.
     */
    @ApiMethod("contactsUnblock")
    static boolean unblock(BotMethod.Call call)
    {
        call.client().contacts().unblock(peer(call));
        return true;
    }

    /**
     * Returns the accounts the bot blocked.
     *
     * @param call The call.
     * @return The accounts.
     */
    @ApiMethod("contactsListBlocked")
    static Object listBlocked(BotMethod.Call call)
    {
        return call.client().contacts().blocked();
    }

    /**
     * Returns what the bot's profile says.
     *
     * @param call The call.
     * @return The fields.
     */
    @ApiMethod("settingsListInformationFields")
    static Object listInformationFields(BotMethod.Call call)
    {
        return call.client().settings().listInformationFields();
    }

    /**
     * Adds a field to the bot's profile.
     *
     * @param call The call.
     * @return False if the bot has the field already.
     */
    @ApiMethod("settingsAddInformationField")
    static Object addInformationField(BotMethod.Call call)
    {
        return call.client().settings().addInformationField(field(call), call.parameters().require("value", String.class), call.parameters().get("privacy", PrivacyState.class));
    }

    /**
     * Changes the value of a field of the bot's profile.
     *
     * @param call The call.
     * @return True.
     */
    @ApiMethod("settingsUpdateInformationField")
    static Object updateInformationField(BotMethod.Call call)
    {
        return call.client().settings().updateInformationField(field(call), call.parameters().require("value", String.class));
    }

    /**
     * Changes who sees a field of the bot's profile.
     *
     * @param call The call.
     * @return True.
     */
    @ApiMethod("settingsUpdateInformationPrivacy")
    static Object updateInformationPrivacy(BotMethod.Call call)
    {
        return call.client().settings().updateInformationPrivacy(field(call), call.parameters().require("privacy", PrivacyState.class));
    }

    /**
     * Removes a field from the bot's profile.
     *
     * @param call The call.
     * @return False if there was none.
     */
    @ApiMethod("settingsDeleteInformationField")
    static Object deleteInformationField(BotMethod.Call call)
    {
        return call.client().settings().deleteInformationField(field(call));
    }

    /**
     * Sets the bot's display picture.
     *
     * @param call The call.
     * @return The picture.
     */
    @ApiMethod("settingsSetPicture")
    static Object setPicture(BotMethod.Call call)
    {
        return call.client().settings().setPicture(call.parameters().require("image", byte[].class));
    }

    /**
     * Removes the bot's display picture.
     *
     * @param call The call.
     * @return False if there was none.
     */
    @ApiMethod("settingsDeletePicture")
    static Object deletePicture(BotMethod.Call call)
    {
        return call.client().settings().deletePicture();
    }

    /**
     * Sets the commands that clients suggest to people.
     *
     * @param call The call.
     * @return The bot's profile.
     */
    @ApiMethod("botsSetCommands")
    static Object setCommands(BotMethod.Call call)
    {
        return call.client().bots().setCommands(call.session().getBot().getAddress(), call.parameters().list("commands", BotCommand.class));
    }

    /**
     * Sets what the bot asks for, which gives it nothing.
     *
     * @param call The call.
     * @return The bot's profile.
     */
    @ApiMethod("botsSetRequirements")
    static Object setRequirements(BotMethod.Call call)
    {
        return call.client().bots().setRequirements(call.session().getBot().getAddress(),
                new BotRequirements(call.parameters().list("permissions", SpacePermission.class), call.parameters().list("scopes", String.class)));
    }

    /**
     * Stores a picture for an alias.
     *
     * @param call The call.
     * @return The picture.
     */
    @ApiMethod("botsPutPicture")
    static Object putPicture(BotMethod.Call call)
    {
        return call.client().bots().putPicture(call.parameters().require("image", byte[].class));
    }

    /**
     * Returns the {@code peer} parameter.
     *
     * @param call The call.
     * @return The account.
     * @throws net.nosial.socialbox.exceptions.SocialboxException With BAD_REQUEST if it is missing or malformed.
     */
    private static PeerAddress peer(BotMethod.Call call)
    {
        return call.parameters().require("peer", PeerAddress.class);
    }

    /**
     * Returns the {@code field} parameter.
     *
     * @param call The call.
     * @return The field's name.
     * @throws net.nosial.socialbox.exceptions.SocialboxException With BAD_REQUEST if it is missing or malformed.
     */
    private static InformationFieldName field(BotMethod.Call call)
    {
        return call.parameters().require("field", InformationFieldName.class);
    }
}
