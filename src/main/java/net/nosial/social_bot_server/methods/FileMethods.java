package net.nosial.social_bot_server.methods;

import net.nosial.social_bot_server.Parameters;
import net.nosial.social_bot_server.ApiMethod;
import net.nosial.social_bot_server.PartialUploads;
import net.nosial.socialbox.enums.ProtocolConstant;
import net.nosial.socialbox.enums.ServerProperty;
import net.nosial.socialbox.enums.StandardError;
import net.nosial.socialbox.exceptions.SocialboxException;
import net.nosial.socialbox.objects.addresses.BoardAddress;
import net.nosial.socialbox.objects.addresses.ChatAddress;
import net.nosial.socialbox.objects.files.FileReference;
import net.nosial.socialbox.server.classes.Configuration;
import net.nosial.socialbox.server.objects.PluginHttpResponse;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

public final class FileMethods
{
    private static final String DEFAULT_CONTENT_TYPE = "application/octet-stream";

    /**
     * Deletes a file the bot uploaded.
     *
     * @param call The call.
     * @return False if there was none.
     */
    @ApiMethod("filesDelete")
    static boolean delete(BotMethod.Call call)
    {
        UUID fileUuid = call.parameters().require("file_uuid", UUID.class);
        var entry = call.client().files().getEntry(call.session().getBot().getAddress().domain(), fileUuid);
        boolean deleted = !call.client().files().delete(List.of(fileUuid)).isEmpty();
        if(entry != null)
        {
            call.client().files().deleteEntry(entry);
        }
        
        return deleted;
    }

    /**
     * Returns whether a method takes its parameters from the query string, because its body is a file.
     *
     * @param method The method.
     * @return True if it does.
     */
    public static boolean takesBody(String method)
    {
        return method.equals("filesUpload");
    }

    /**
     * Takes a whole file, or with {@code size} the next part of one.
     *
     * @param call The call.
     * @return The reference of the uploaded file, or how much of it was received while parts are missing.
     * @throws IOException If the file cannot be written.
     */
    @ApiMethod("filesUpload")
    static Object receive(BotMethod.Call call) throws IOException
    {
        Parameters parameters = call.parameters();
        byte[] body = call.request().body();
        if(!parameters.has("size") && !parameters.has("upload_uuid"))
        {
            return withFile(call, body, file -> upload(call, file));
        }

        parameters.require("name", String.class);
        PartialUploads uploads = new PartialUploads(call.session().getTemporary());
        long token = call.session().getTokenId();
        long offset = parameters.get("offset", Long.class, 0L);
        UUID uploadUuid = parameters.get("upload_uuid", UUID.class);
        if(uploadUuid == null)
        {
            uploadUuid = uploads.begin(token, parameters.require("size", Long.class), Configuration.getLimitsConfiguration().get(ServerProperty.MAX_FILE_SIZE));
        }

        Path file = uploads.append(token, uploadUuid, offset, body);
        if(file == null)
        {
            return Map.of("upload_uuid", uploadUuid, "received", offset + body.length);
        }

        try
        {
            return upload(call, file);
        }
        finally
        {
            Files.deleteIfExists(file);
        }
    }

    /**
     * Uploads a file to the chat or board the parameters name, or else to the bot's own files.
     *
     * @param call The call.
     * @param file The file.
     * @return The reference of the uploaded file.
     * @throws SocialboxException With BAD_REQUEST if a parameter is missing or malformed.
     */
    private static FileReference upload(BotMethod.Call call, Path file)
    {
        Parameters parameters = call.parameters();
        String name = parameters.require("name", String.class);
        String contentType = parameters.get("content_type", String.class, call.request().headers().getOrDefault("content-type", DEFAULT_CONTENT_TYPE));
        if(parameters.has("chat"))
        {
            return call.client().chats().uploadFile(parameters.require("chat", ChatAddress.class), file, name, contentType);
        }

        if(parameters.has("chat_uuid"))
        {
            return call.client().chats().uploadDirectFile(parameters.require("chat_uuid", UUID.class), file, name, contentType);
        }

        if(parameters.has("board"))
        {
            return call.client().boards().uploadFile(parameters.require("board", BoardAddress.class), file, name, contentType);
        }

        return call.client().files().upload(file, name, contentType, null).reference();
    }

    /**
     * Answers with the bytes of a file, or with {@code offset} a part of them.
     *
     * @param call The call.
     * @return The response.
     * @throws SocialboxException With BAD_REQUEST if the reference is malformed or the offset is outside of the file,
     * LIMIT_EXCEEDED if the file is too large to be sent whole.
     * @throws IOException If reading fails.
     */
    @ApiMethod("filesDownload")
    static PluginHttpResponse download(BotMethod.Call call) throws IOException
    {
        FileReference reference = call.parameters().require("file", FileReference.class);
        long limit = ProtocolConstant.MAX_FRAME_SIZE.getValue();
        Long offset = call.parameters().get("offset", Long.class);
        if(!reference.isWellFormed() || (offset != null && (offset < 0 || offset > reference.size())))
        {
            throw new SocialboxException(StandardError.BAD_REQUEST, "The file reference is malformed or the offset is outside of the file");
        }

        if(offset == null && reference.size() > limit)
        {
            throw new SocialboxException(StandardError.LIMIT_EXCEEDED, "Files larger than " + limit + " bytes are downloaded in parts, with an offset");
        }

        byte[] bytes = offset == null ? call.client().files().downloadBytes(reference) : part(call, reference, offset, (int) Math.min(limit, reference.size() - offset));

        return new PluginHttpResponse(200, DEFAULT_CONTENT_TYPE, bytes, Map.of("Cache-Control", "no-store",
                "Content-Disposition", "attachment", "X-Content-Type-Options", "nosniff"));
    }

    /**
     * Downloads a part of a file.
     *
     * @param call The call.
     * @param reference The file.
     * @param offset Where the part starts.
     * @param length Its length in bytes.
     * @return The bytes.
     * @throws IOException If reading fails or the file ends too early.
     */
    private static byte[] part(BotMethod.Call call, FileReference reference, long offset, int length) throws IOException
    {
        ByteBuffer part = ByteBuffer.allocate(length);
        try(var stream = call.client().files().stream(reference))
        {
            stream.position(offset);
            while(part.hasRemaining())
            {
                if(stream.read(part) < 0)
                {
                    throw new IOException("The file ended before its size");
                }
            }
        }

        return part.array();
    }

    /**
     * Runs work on the {@code image} parameter.
     *
     * @param call The call.
     * @param work The work, given a file with the image that is deleted afterwards.
     * @param <T> The result type.
     * @return The result of the work.
     * @throws SocialboxException With BAD_REQUEST if the image is missing or malformed.
     * @throws IOException If the file cannot be written.
     */
    static <T> T withImage(BotMethod.Call call, Function<Path, T> work) throws IOException
    {
        return withFile(call, call.parameters().require("image", byte[].class), work);
    }

    /**
     * Runs work on bytes that it needs as a file.
     *
     * @param call The call.
     * @param bytes The bytes.
     * @param work The work, given a file with the bytes that is deleted afterwards.
     * @param <T> The result type.
     * @return The result of the work.
     * @throws IOException If the file cannot be written.
     */
    private static <T> T withFile(BotMethod.Call call, byte[] bytes, Function<Path, T> work) throws IOException
    {
        Path file = Files.createTempFile(call.session().getTemporary(), "upload", null);
        try
        {
            Files.write(file, bytes);
            return work.apply(file);
        }
        finally
        {
            Files.deleteIfExists(file);
        }
    }
}
