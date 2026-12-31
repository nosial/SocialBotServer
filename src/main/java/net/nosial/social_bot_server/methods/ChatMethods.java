package net.nosial.social_bot_server.methods;

import net.nosial.social_bot_server.Parameters;
import net.nosial.social_bot_server.ApiMethod;
import net.nosial.socialbox.classes.ChatRules;
import net.nosial.socialbox.client.methods.ChatsMethods;
import net.nosial.socialbox.enums.ProtocolConstant;
import net.nosial.socialbox.enums.StandardError;
import net.nosial.socialbox.enums.chats.ChatEntryType;
import net.nosial.socialbox.enums.spaces.SpacePermission;
import net.nosial.socialbox.enums.spaces.SpacePropertyName;
import net.nosial.socialbox.enums.spaces.SpaceRole;
import net.nosial.socialbox.exceptions.SocialboxException;
import net.nosial.socialbox.objects.Alias;
import net.nosial.socialbox.objects.addresses.ChatAddress;
import net.nosial.socialbox.objects.addresses.PeerAddress;
import net.nosial.socialbox.objects.chats.ChatContent;
import net.nosial.socialbox.objects.chats.ChatForward;
import net.nosial.socialbox.objects.chats.ChatMessage;
import net.nosial.socialbox.objects.chats.ChatMessageView;
import net.nosial.socialbox.objects.chats.DirectChat;
import net.nosial.socialbox.objects.shareables.Shareable;

import java.io.IOException;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

public final class ChatMethods
{
    /**
     * A direct chat without its keys, which never leave the server.
     *
     * @param chatUuid The chat.
     * @param peer The other account.
     * @param state {@code pending}, {@code active}, {@code declined} or {@code closed}.
     * @param initiator Whether the bot started it.
     * @param created When it was started, in milliseconds.
     * @param alias The identity of another network whoever started it speaks for, null if none.
     */
    public record DirectChatView(UUID chatUuid, PeerAddress peer, String state, boolean initiator, long created, Alias alias)
    {
        /**
         * Creates the view of a direct chat.
         *
         * @param chat The chat.
         * @return The view.
         */
        static DirectChatView of(DirectChat chat)
        {
            return new DirectChatView(chat.chatUuid(), chat.peer(), chat.state(), chat.initiator(), chat.created(), chat.alias());
        }
    }

    /**
     * Where a message to forward is: in a group chat or a direct chat.
     *
     * @param chat The group chat, null for a direct chat.
     * @param chatUuid The direct chat, null for a group chat.
     * @param messageUuid The message.
     */
    public record MessagePlace(ChatAddress chat, UUID chatUuid, UUID messageUuid)
    {
        /**
         * Checks that the place names a message and exactly one chat, which is not a private one.
         *
         * @throws IllegalArgumentException If it does not.
         */
        public MessagePlace
        {
            if(messageUuid == null || (chat == null) == (chatUuid == null) || (chat != null && chat.isPrivate()))
            {
                throw new IllegalArgumentException("A forward names a message_uuid and either a public chat or a chat_uuid");
            }
        }
    }

    /**
     * Returns the chat methods of the bot's client.
     *
     * @param call The call.
     * @return The methods.
     */
    private static ChatsMethods chats(BotMethod.Call call)
    {
        return call.client().chats();
    }

    /**
     * Returns the {@code chat_uuid} parameter, which names a direct chat.
     *
     * @param call The call.
     * @return The chat.
     * @throws SocialboxException With BAD_REQUEST if it is missing or malformed.
     */
    private static UUID chatUuid(BotMethod.Call call)
    {
        return call.parameters().require("chat_uuid", UUID.class);
    }

    /**
     * Returns the {@code chat} parameter, which names a group chat.
     *
     * @param call The call.
     * @return The chat.
     * @throws SocialboxException With BAD_REQUEST if it is missing, malformed or private.
     */
    private static ChatAddress chat(BotMethod.Call call)
    {
        ChatAddress chat = call.parameters().require("chat", ChatAddress.class);
        if(chat.isPrivate())
        {
            throw new SocialboxException(StandardError.BAD_REQUEST, "Bots take part in public group chats only");
        }

        return chat;
    }

    /**
     * Returns the {@code message_uuid} parameter.
     *
     * @param call The call.
     * @return The message.
     * @throws SocialboxException With BAD_REQUEST if it is missing or malformed.
     */
    private static UUID messageUuid(BotMethod.Call call)
    {
        return call.parameters().require("message_uuid", UUID.class);
    }

    /**
     * Makes the content of a message from the parameters.
     *
     * @param call The call.
     * @return The content.
     * @throws SocialboxException With BAD_REQUEST if it is empty or a parameter is malformed, NOT_FOUND if the message
     * to forward does not exist.
     */
    private static ChatContent content(BotMethod.Call call)
    {
        Parameters parameters = call.parameters();
        ChatContent content = new ChatContent(parameters.get("text", String.class), parameters.list("mentions", PeerAddress.class),
                parameters.list("items", Shareable.class), parameters.has("forward") ? forward(call, parameters.require("forward", MessagePlace.class)) : null, null, null, 0, parameters.get("alias", Alias.class));
        if(!content.hasBody())
        {
            throw new SocialboxException(StandardError.BAD_REQUEST, "A message needs a text, items or a forward");
        }

        return content;
    }

    /**
     * Forwards a message as its author signed it.
     *
     * @param call The call.
     * @param place Where the message is.
     * @return The forward.
     * @throws SocialboxException With NOT_FOUND if there is no such message.
     */
    private static ChatForward forward(BotMethod.Call call, MessagePlace place)
    {
        Stream<ChatMessageView> messages = place.chat() != null ? chats(call).getMessages(place.chat(), List.of(place.messageUuid())).stream() :
                chats(call).direct(place.chatUuid()).messages().stream();
        ChatMessageView view = messages.filter(message -> message.message() != null && message.message().messageUuid().equals(place.messageUuid()) &&
                message.content() != null).findFirst().orElseThrow(() -> new SocialboxException(StandardError.NOT_FOUND, "There is no such message to forward"));
        ChatMessage original = view.edit() == null ? view.message() : view.edit();
        return new ChatForward(place.chat() == null ? "direct" : place.chat().toString(), original, view.content());
    }

    /**
     * Starts a direct chat.
     *
     * @param call The call.
     * @return The chat.
     */
    @ApiMethod("chatsStartDirect")
    static Object startDirect(BotMethod.Call call)
    {
        return DirectChatView.of(chats(call).startDirect(call.parameters().require("peer", PeerAddress.class), call.parameters().get("alias", Alias.class)));
    }

    /**
     * Returns the bot's direct chats.
     *
     * @param call The call.
     * @return The chats.
     */
    @ApiMethod("chatsListDirect")
    static Object listDirect(BotMethod.Call call)
    {
        return chats(call).listDirectChats().stream().map(DirectChatView::of).toList();
    }

    /**
     * Sends a message to a direct chat.
     *
     * @param call The call.
     * @return The message.
     */
    @ApiMethod("chatsSendDirect")
    static Object sendDirect(BotMethod.Call call)
    {
        return chats(call).sendDirect(chatUuid(call), content(call), call.parameters().get("reply_to_uuid", UUID.class));
    }

    /**
     * Replaces the content of one of the bot's messages in a direct chat.
     *
     * @param call The call.
     * @return The edit.
     */
    @ApiMethod("chatsEditDirect")
    static Object editDirect(BotMethod.Call call)
    {
        return chats(call).editDirect(chatUuid(call), messageUuid(call), content(call));
    }

    /**
     * Deletes one of the bot's messages in a direct chat.
     *
     * @param call The call.
     * @return The deletion.
     */
    @ApiMethod("chatsDeleteDirect")
    static Object deleteDirect(BotMethod.Call call)
    {
        return chats(call).deleteDirect(chatUuid(call), messageUuid(call));
    }

    /**
     * Reacts to a message in a direct chat.
     *
     * @param call The call.
     * @return The reaction.
     */
    @ApiMethod("chatsReactDirect")
    static Object reactDirect(BotMethod.Call call)
    {
        return chats(call).reactDirect(chatUuid(call), messageUuid(call), call.parameters().get("reaction", String.class, ""));
    }

    /**
     * Tells the other side that the bot read a direct chat up to a message.
     *
     * @param call The call.
     * @return The marker.
     */
    @ApiMethod("chatsMarkReadDirect")
    static Object markReadDirect(BotMethod.Call call)
    {
        return chats(call).markReadDirect(chatUuid(call), messageUuid(call));
    }

    /**
     * Shows the other side of a direct chat that the bot is typing.
     *
     * @param call The call.
     * @return True.
     */
    @ApiMethod("chatsTypingDirect")
    static boolean typingDirect(BotMethod.Call call)
    {
        chats(call).typingDirect(chatUuid(call));
        return true;
    }

    /**
     * Accepts an invitation, and follows the group from now on.
     *
     * @param call The call.
     * @return What the group says about itself.
     */
    @ApiMethod("chatsJoin")
    static Object join(BotMethod.Call call)
    {
        var info = chats(call).join(chat(call));
        call.session().getBot().refresh();
        return info;
    }

    /**
     * Declines an invitation.
     *
     * @param call The call.
     * @return True.
     */
    @ApiMethod("chatsDecline")
    static boolean decline(BotMethod.Call call)
    {
        chats(call).append(chat(call), ChatEntryType.DECLINE, null, null, null, null, null);
        return true;
    }

    /**
     * Leaves a group chat.
     *
     * @param call The call.
     * @return True.
     */
    @ApiMethod("chatsLeave")
    static boolean leave(BotMethod.Call call)
    {
        chats(call).leave(chat(call));
        call.session().getBot().refresh();
        return true;
    }

    /**
     * Looks up a group chat.
     *
     * @param call The call.
     * @return What the group says about itself.
     */
    @ApiMethod("chatsResolve")
    static Object resolve(BotMethod.Call call)
    {
        return chats(call).resolve(chat(call));
    }

    /**
     * Sends a message to a group chat.
     *
     * @param call The call.
     * @return The message.
     */
    @ApiMethod("chatsSend")
    static Object send(BotMethod.Call call)
    {
        return chats(call).send(chat(call), content(call), call.parameters().get("reply_to_uuid", UUID.class));
    }

    /**
     * Replaces the content of one of the bot's messages in a group chat.
     *
     * @param call The call.
     * @return The edit.
     */
    @ApiMethod("chatsEdit")
    static Object edit(BotMethod.Call call)
    {
        return chats(call).edit(chat(call), messageUuid(call), content(call));
    }

    /**
     * Deletes one of the bot's messages in a group chat.
     *
     * @param call The call.
     * @return The deletion.
     */
    @ApiMethod("chatsDeleteMessage")
    static Object deleteMessage(BotMethod.Call call)
    {
        return chats(call).deleteMessage(chat(call), messageUuid(call));
    }

    /**
     * Reacts to a message in a group chat.
     *
     * @param call The call.
     * @return The reaction.
     */
    @ApiMethod("chatsReact")
    static Object react(BotMethod.Call call)
    {
        return chats(call).react(chat(call), messageUuid(call), call.parameters().get("reaction", String.class, ""));
    }

    /**
     * Shows a group chat that the bot is typing.
     *
     * @param call The call.
     * @return True.
     */
    @ApiMethod("chatsTyping")
    static boolean typing(BotMethod.Call call)
    {
        chats(call).typing(chat(call));
        return true;
    }

    /**
     * Returns messages of a group chat from newest to oldest.
     *
     * @param call The call.
     * @return The messages.
     */
    @ApiMethod("chatsListHistory")
    static Object listHistory(BotMethod.Call call)
    {
        return chats(call).listHistory(chat(call), call.parameters().get("before", Long.class), call.parameters().get("limit", Integer.class, ProtocolConstant.MAX_PAGE.getInt()));
    }

    /**
     * Returns single messages of a group chat.
     *
     * @param call The call.
     * @return The messages.
     */
    @ApiMethod("chatsGetMessages")
    static Object getMessages(BotMethod.Call call)
    {
        return chats(call).getMessages(chat(call), call.parameters().list("message_uuids", UUID.class));
    }

    /**
     * Returns the members of a group chat.
     *
     * @param call The call.
     * @return A page of members.
     */
    @ApiMethod("chatsListMembers")
    static Object listMembers(BotMethod.Call call)
    {
        return chats(call).listMembers(chat(call), call.parameters().get("page", Integer.class, 1));
    }

    /**
     * Returns what an account may do in a group chat.
     *
     * @param call The call.
     * @return Its role and permissions.
     */
    @ApiMethod("chatsGetMember")
    static Object getMember(BotMethod.Call call)
    {
        var state = chats(call).getState(chat(call));
        PeerAddress account = call.parameters().require("account", PeerAddress.class);
        SpaceRole role = state.roleOf(account);
        Set<SpacePermission> permissions = role == SpaceRole.OWNER ? EnumSet.complementOf(EnumSet.of(SpacePermission.UNKNOWN)) :
                role == SpaceRole.ADMIN ? state.getAdmins().getOrDefault(account, Set.of()) : Set.of();
        return Map.of("role", role, "permissions", permissions);
    }

    /**
     * Invites an account to a group chat.
     *
     * @param call The call.
     * @return True.
     */
    @ApiMethod("chatsInvite")
    static boolean invite(BotMethod.Call call)
    {
        chats(call).invite(chat(call), call.parameters().require("account", PeerAddress.class), call.parameters().get("role", SpaceRole.class),
                call.parameters().list("permissions", SpacePermission.class));
        return true;
    }

    /**
     * Moderates a message.
     *
     * @param call The call.
     * @return True.
     * @throws SocialboxException With BAD_REQUEST if the type is no action on a message.
     */
    @ApiMethod("chatsAct")
    static boolean act(BotMethod.Call call)
    {
        ChatEntryType type = call.parameters().require("type", ChatEntryType.class);
        if(!ChatRules.actsOnMessage(type))
        {
            throw new SocialboxException(StandardError.BAD_REQUEST, "The type is an action on a message");
        }
        
        chats(call).append(chat(call), type, null, null, null, null, messageUuid(call));
        return true;
    }

    /**
     * Changes what a group chat says about itself.
     *
     * @param call The call.
     * @return True.
     */
    @ApiMethod("chatsSetProperty")
    static boolean setProperty(BotMethod.Call call)
    {
        chats(call).setProperty(chat(call), call.parameters().require("name", SpacePropertyName.class), call.parameters().get("value", String.class));
        return true;
    }

    /**
     * Sets the display picture of a group chat.
     *
     * @param call The call.
     * @return The picture.
     * @throws IOException If the image cannot be written to a file.
     */
    @ApiMethod("chatsSetPicture")
    static Object setPicture(BotMethod.Call call) throws IOException
    {
        return FileMethods.withImage(call, image -> chats(call).setPicture(chat(call), image));
    }

    /**
     * Removes the display picture of a group chat.
     *
     * @param call The call.
     * @return True.
     */
    @ApiMethod("chatsDeletePicture")
    static boolean deletePicture(BotMethod.Call call)
    {
        chats(call).deletePicture(chat(call));
        return true;
    }
}
