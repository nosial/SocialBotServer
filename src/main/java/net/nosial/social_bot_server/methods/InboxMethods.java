package net.nosial.social_bot_server.methods;

import net.nosial.social_bot_server.Parameters;
import net.nosial.social_bot_server.ApiMethod;
import net.nosial.socialbox.client.classes.SocialboxBot;
import net.nosial.socialbox.client.objects.inbox.MailDraft;
import net.nosial.socialbox.enums.StandardError;
import net.nosial.socialbox.enums.inbox.InboxMessageType;
import net.nosial.socialbox.exceptions.SocialboxException;
import net.nosial.socialbox.objects.addresses.Hotlink;
import net.nosial.socialbox.objects.addresses.PeerAddress;
import net.nosial.socialbox.objects.inbox.Message;
import net.nosial.socialbox.objects.inbox.MessageAlias;
import net.nosial.socialbox.objects.inbox.NotificationAction;
import net.nosial.socialbox.objects.inbox.NotificationContent;
import net.nosial.socialbox.objects.shareables.Shareable;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

public final class InboxMethods
{
    private static final String REPLY_PREFIX = "RE: ";
    private static final String DEFAULT_CATEGORY = "bot.notification";

    /**
     * Sends mail, or answers mail.
     *
     * @param call The call.
     * @return The mail's UUID and the outcome for each recipient.
     */
    @ApiMethod("inboxSend")
    static Object send(BotMethod.Call call)
    {
        // Through the bot, which remembers the recipients so that only their button presses count
        return call.session().getBot().send(draft(call));
    }

    /**
     * Deletes mail the bot received.
     *
     * @param call The call.
     * @return True.
     * @throws SocialboxException With NOT_FOUND if the bot received no such mail.
     */
    @ApiMethod("inboxDelete")
    static boolean delete(BotMethod.Call call)
    {
        UUID messageUuid = call.parameters().require("message_uuid", UUID.class);
        received(call, messageUuid);
        call.client().getHistory().forget(SocialboxBot.RECEIVED, messageUuid.toString());
        return true;
    }

    /**
     * Sends a notification.
     *
     * @param call The call.
     * @return The notification's UUID and the outcome for each recipient.
     * @throws SocialboxException With BAD_REQUEST if it is malformed, or not one that clients accept from a bot.
     */
    @ApiMethod("notificationsSend")
    static Object sendNotification(BotMethod.Call call)
    {
        Parameters parameters = call.parameters();
        NotificationContent content = new NotificationContent(parameters.get("category", String.class, DEFAULT_CATEGORY), parameters.get("title", String.class),
                parameters.get("text", String.class), parameters.get("count", Integer.class, 1), parameters.get("link", Hotlink.class),
                parameters.get("unsubscribable", Boolean.class, true), parameters.list("actions", NotificationAction.class));
        if(!content.isWellFormed())
        {
            throw new SocialboxException(StandardError.BAD_REQUEST, "The notification is malformed");
        }
        
        List<PeerAddress> to = parameters.list("to", PeerAddress.class);
        // Their clients would drop it without a word
        if(!to.stream().allMatch(recipient -> content.mayComeFrom(call.session().getBot().getAddress(), recipient)))
        {
            throw new SocialboxException(StandardError.BAD_REQUEST, "A bot's notification has a category of its own and links to its own domain");
        }
        
        return call.session().getBot().send(MailDraft.notification(to, content, parameters.get("thread_uuid", UUID.class)));
    }

    /**
     * Returns a message the bot received.
     *
     * @param call The call.
     * @param messageUuid The message.
     * @return The message.
     * @throws SocialboxException With NOT_FOUND if the bot received no such message.
     */
    private static Message received(BotMethod.Call call, UUID messageUuid)
    {
        Message message = call.session().getReceived(messageUuid);
        if(message == null)
        {
            throw new SocialboxException(StandardError.NOT_FOUND, "The bot received no such message");
        }

        return message;
    }

    /**
     * Makes the mail a request describes. A reply takes its recipients, subject and thread from the message it answers,
     * and what the request names is added to that.
     *
     * @param call The call.
     * @return The mail.
     * @throws SocialboxException With NOT_FOUND if the message to reply to does not exist, BAD_REQUEST if a parameter
     * is malformed.
     */
    private static MailDraft draft(BotMethod.Call call)
    {
        Parameters parameters = call.parameters();
        String text = parameters.get("text", String.class);
        List<PeerAddress> to = parameters.list("to", PeerAddress.class);
        List<PeerAddress> cc = parameters.list("cc", PeerAddress.class);
        List<PeerAddress> bcc = parameters.list("bcc", PeerAddress.class);
        List<MessageAlias> aliases = parameters.list("aliases", MessageAlias.class);
        MailDraft draft = new MailDraft(InboxMessageType.MAIL, to, cc, bcc, parameters.get("subject", String.class), text, null, null, null, null,
                parameters.get("thread_uuid", UUID.class), aliases);
        if(parameters.has("reply_to_uuid"))
        {
            MailDraft reply = MailDraft.replyTo(received(call, parameters.require("reply_to_uuid", UUID.class)), call.session().getBot().getAddress(),
                    parameters.get("reply_all", Boolean.class, false), REPLY_PREFIX, text);
            draft = reply.withRecipients(union(reply.to(), to), union(reply.cc(), cc), bcc).withAliases(union(reply.aliases(), aliases));
        }

        return draft.withItems(parameters.list("items", Shareable.class)).withReplyTo(parameters.list("reply_to", PeerAddress.class));
    }

    /**
     * Joins two lists without repeating anything.
     *
     * @param first The first list.
     * @param second The second list.
     * @param <T> The item type.
     * @return The items of both, in order.
     */
    private static <T> List<T> union(List<T> first, List<T> second)
    {
        return Stream.concat(first.stream(), second.stream()).distinct().toList();
    }
}
