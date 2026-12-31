package net.nosial.social_bot_server.methods;

import net.nosial.social_bot_server.Parameters;
import net.nosial.social_bot_server.ApiMethod;
import net.nosial.socialbox.classes.BoardRules;
import net.nosial.socialbox.client.methods.BoardsMethods;
import net.nosial.socialbox.enums.StandardError;
import net.nosial.socialbox.enums.boards.BoardEntryType;
import net.nosial.socialbox.enums.boards.BoardSort;
import net.nosial.socialbox.enums.spaces.SpacePermission;
import net.nosial.socialbox.enums.spaces.SpacePropertyName;
import net.nosial.socialbox.exceptions.SocialboxException;
import net.nosial.socialbox.objects.Alias;
import net.nosial.socialbox.objects.addresses.BoardAddress;
import net.nosial.socialbox.objects.addresses.PeerAddress;
import net.nosial.socialbox.objects.boards.BoardContent;
import net.nosial.socialbox.objects.boards.BoardItemView;
import net.nosial.socialbox.objects.shareables.Shareable;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

public final class BoardMethods
{
    /**
     * Accepts an invitation, and follows the board from now on.
     *
     * @param call The call.
     * @return What the board says about itself.
     */
    @ApiMethod("boardsJoin")
    static Object join(BotMethod.Call call)
    {
        var info = boards(call).join(board(call));
        call.session().getBot().refresh();
        return info;
    }

    /**
     * Declines an invitation.
     *
     * @param call The call.
     * @return What the board says about itself.
     */
    @ApiMethod("boardsDecline")
    static Object decline(BotMethod.Call call)
    {
        return boards(call).decline(board(call));
    }

    /**
     * Leaves a board.
     *
     * @param call The call.
     * @return True.
     */
    @ApiMethod("boardsLeave")
    static boolean leave(BotMethod.Call call)
    {
        boards(call).append(board(call), BoardEntryType.LEAVE, null, null, null, null, null);
        boards(call).unsubscribe(board(call));
        call.session().getBot().refresh();
        return true;
    }

    /**
     * Looks up a board.
     *
     * @param call The call.
     * @return What the board says about itself.
     */
    @ApiMethod("boardsResolve")
    static Object resolve(BotMethod.Call call)
    {
        return boards(call).resolve(board(call));
    }

    /**
     * Writes a post.
     *
     * @param call The call.
     * @return The post.
     */
    @ApiMethod("boardsPost")
    static Object post(BotMethod.Call call)
    {
        return boards(call).post(board(call), content(call));
    }

    /**
     * Comments on a post, or answers a comment.
     *
     * @param call The call.
     * @return The comment.
     */
    @ApiMethod("boardsComment")
    static Object comment(BotMethod.Call call)
    {
        return boards(call).comment(board(call), item(call), call.parameters().require("text", String.class));
    }

    /**
     * Replaces the content of one of the bot's items.
     *
     * @param call The call.
     * @return The item.
     */
    @ApiMethod("boardsEdit")
    static Object edit(BotMethod.Call call)
    {
        return boards(call).edit(board(call), item(call), content(call));
    }

    /**
     * Deletes one of the bot's items.
     *
     * @param call The call.
     * @return The item.
     */
    @ApiMethod("boardsDeleteItem")
    static Object deleteItem(BotMethod.Call call)
    {
        return boards(call).deleteItem(board(call), item(call));
    }

    /**
     * Votes on an item.
     *
     * @param call The call.
     * @return The item with its new score.
     */
    @ApiMethod("boardsVote")
    static Object vote(BotMethod.Call call)
    {
        return boards(call).vote(board(call), itemUuid(call), call.parameters().require("value", Integer.class));
    }

    /**
     * Returns the posts of a board.
     *
     * @param call The call.
     * @return A page of posts.
     */
    @ApiMethod("boardsListPosts")
    static Object listPosts(BotMethod.Call call)
    {
        return boards(call).listPosts(board(call), call.parameters().get("sort", BoardSort.class), call.parameters().get("page", Integer.class, 1));
    }

    /**
     * Returns the comments under a post.
     *
     * @param call The call.
     * @return The comments.
     */
    @ApiMethod("boardsListComments")
    static Object listComments(BotMethod.Call call)
    {
        return boards(call).listComments(board(call), itemUuid(call));
    }

    /**
     * Returns single items.
     *
     * @param call The call.
     * @return The items.
     */
    @ApiMethod("boardsGetItems")
    static Object getItems(BotMethod.Call call)
    {
        return boards(call).getItems(board(call), call.parameters().list("item_uuids", UUID.class));
    }

    /**
     * Invites an account as an administrator.
     *
     * @param call The call.
     * @return What the board says about itself.
     */
    @ApiMethod("boardsInvite")
    static Object invite(BotMethod.Call call)
    {
        return boards(call).invite(board(call), call.parameters().require("account", PeerAddress.class), call.parameters().list("permissions", SpacePermission.class));
    }

    /**
     * Moderates an item.
     *
     * @param call The call.
     * @return What the board says about itself.
     * @throws SocialboxException With BAD_REQUEST if the type is no action on an item.
     */
    @ApiMethod("boardsAct")
    static Object act(BotMethod.Call call)
    {
        BoardEntryType type = call.parameters().require("type", BoardEntryType.class);
        if(!BoardRules.actsOnItem(type))
        {
            throw new SocialboxException(StandardError.BAD_REQUEST, "The type is an action on an item");
        }
        
        return boards(call).act(board(call), type, null, itemUuid(call));
    }

    /**
     * Changes what a board says about itself.
     *
     * @param call The call.
     * @return True.
     */
    @ApiMethod("boardsSetProperty")
    static boolean setProperty(BotMethod.Call call)
    {
        boards(call).setProperty(board(call), call.parameters().require("name", SpacePropertyName.class), call.parameters().get("value", String.class));
        return true;
    }

    /**
     * Sets the display picture of a board.
     *
     * @param call The call.
     * @return The picture.
     * @throws IOException If the image cannot be written to a file.
     */
    @ApiMethod("boardsSetPicture")
    static Object setPicture(BotMethod.Call call) throws IOException
    {
        return FileMethods.withImage(call, image -> boards(call).setPicture(board(call), image));
    }

    /**
     * Removes the display picture of a board.
     *
     * @param call The call.
     * @return True.
     */
    @ApiMethod("boardsDeletePicture")
    static boolean deletePicture(BotMethod.Call call)
    {
        boards(call).deletePicture(board(call));
        return true;
    }

    /**
     * Returns the board methods of the bot's client.
     *
     * @param call The call.
     * @return The methods.
     */
    private static BoardsMethods boards(BotMethod.Call call)
    {
        return call.client().boards();
    }

    /**
     * Returns the {@code board} parameter.
     *
     * @param call The call.
     * @return The board.
     * @throws SocialboxException With BAD_REQUEST if it is missing, malformed or private.
     */
    private static BoardAddress board(BotMethod.Call call)
    {
        BoardAddress board = call.parameters().require("board", BoardAddress.class);
        if(board.isPrivate())
        {
            throw new SocialboxException(StandardError.BAD_REQUEST, "Bots take part in public boards only");
        }

        return board;
    }

    /**
     * Returns the {@code item_uuid} parameter.
     *
     * @param call The call.
     * @return The item.
     * @throws SocialboxException With BAD_REQUEST if it is missing or malformed.
     */
    private static UUID itemUuid(BotMethod.Call call)
    {
        return call.parameters().require("item_uuid", UUID.class);
    }

    /**
     * Fetches the item a call names.
     *
     * @param call The call.
     * @return The item.
     * @throws SocialboxException With NOT_FOUND if the board has no such item.
     */
    private static BoardItemView item(BotMethod.Call call)
    {
        return boards(call).getItems(board(call), List.of(itemUuid(call))).stream().findFirst().orElseThrow(() ->
                new SocialboxException(StandardError.NOT_FOUND, "No such item"));
    }

    /**
     * Makes the content of a post or edit from the parameters.
     *
     * @param call The call.
     * @return The content.
     * @throws SocialboxException With BAD_REQUEST if a parameter is malformed.
     */
    private static BoardContent content(BotMethod.Call call)
    {
        Parameters parameters = call.parameters();
        return new BoardContent(parameters.get("title", String.class), parameters.get("text", String.class), parameters.list("items", Shareable.class),
                parameters.get("alias", Alias.class));
    }
}
