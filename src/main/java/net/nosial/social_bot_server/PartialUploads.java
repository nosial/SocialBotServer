package net.nosial.social_bot_server;

import net.nosial.socialbox.enums.StandardError;
import net.nosial.socialbox.exceptions.SocialboxException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public final class PartialUploads
{
    static final int MAX_PENDING = 4;
    private static final long LIFETIME_MILLIS = TimeUnit.HOURS.toMillis(1);
    private static final Object LOCK = new Object();

    private final Path directory;

    /**
     * Creates a view of the uploads below a directory.
     *
     * @param directory The directory, in which the uploads have one of their own.
     */
    public PartialUploads(Path directory)
    {
        this.directory = directory.resolve("uploads");
    }

    /**
     * Begins an upload.
     *
     * @param tokenId The bot's token.
     * @param size The size of the whole file in bytes.
     * @param maximum The largest size allowed.
     * @return The upload.
     * @throws SocialboxException With LIMIT_EXCEEDED if the size is not allowed or the bot has too many unfinished
     * uploads.
     * @throws IOException If the file cannot be created.
     */
    public UUID begin(long tokenId, long size, long maximum) throws IOException
    {
        if(size < 1 || size > maximum)
        {
            throw new SocialboxException(StandardError.LIMIT_EXCEEDED, "A file in parts has 1 to " + maximum + " bytes");
        }

        synchronized(LOCK)
        {
            this.sweep();
            if(this.list(tokenId + "_*").size() >= MAX_PENDING)
            {
                throw new SocialboxException(StandardError.LIMIT_EXCEEDED, "At most " + MAX_PENDING + " uploads can be unfinished");
            }

            UUID upload = UUID.randomUUID();
            Files.createDirectories(this.directory);
            Files.createFile(this.directory.resolve(tokenId + "_" + upload + "_" + size));
            return upload;
        }
    }

    /**
     * Appends a part.
     *
     * @param tokenId The bot's token.
     * @param upload The upload.
     * @param offset Where the part starts, which must be where the last one ended.
     * @param part The bytes.
     * @return The file once it is complete, which the caller deletes, or null while parts are missing.
     * @throws SocialboxException With NOT_FOUND if there is no such upload, CONFLICT if the part starts elsewhere,
     * BAD_REQUEST if it is empty or too long.
     * @throws IOException If writing fails.
     */
    public Path append(long tokenId, UUID upload, long offset, byte[] part) throws IOException
    {
        synchronized(LOCK)
        {
            Path file = this.list(tokenId + "_" + upload + "_*").stream().findFirst()
                    .orElseThrow(() -> new SocialboxException(StandardError.NOT_FOUND, "There is no such upload"));
            long size = Long.parseLong(file.getFileName().toString().split("_")[2]);
            long received = Files.size(file);
            if(offset != received)
            {
                throw new SocialboxException(StandardError.CONFLICT, "The next part starts at " + received, Map.of("received", received));
            }

            if(part.length == 0 || part.length > size - received)
            {
                throw new SocialboxException(StandardError.BAD_REQUEST, "The part is empty or longer than the rest of the file");
            }

            Files.write(file, part, StandardOpenOption.APPEND);
            if(received + part.length < size)
            {
                return null;
            }

            // Out of the way of another request that names the upload
            return Files.move(file, Files.createTempFile(this.directory, "complete_0_", null), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * Deletes the unfinished uploads of a bot.
     *
     * @param tokenId The bot's token.
     * @throws IOException If deleting fails.
     */
    void delete(long tokenId) throws IOException
    {
        for(Path file : this.list(tokenId + "_*"))
        {
            Files.deleteIfExists(file);
        }
    }

    /**
     * Deletes the unfinished uploads nobody continued.
     *
     * @throws IOException If deleting fails.
     */
    void sweep() throws IOException
    {
        long before = System.currentTimeMillis() - LIFETIME_MILLIS;
        for(Path file : this.list("*_*_*"))
        {
            if(Files.getLastModifiedTime(file).toMillis() < before)
            {
                Files.deleteIfExists(file);
            }
        }
    }

    /**
     * Lists the files of uploads.
     *
     * @param glob The pattern of their names.
     * @return The files, empty if nothing was uploaded in parts yet.
     * @throws IOException If listing fails.
     */
    private List<Path> list(String glob) throws IOException
    {
        List<Path> files = new ArrayList<>();
        try(var found = Files.newDirectoryStream(this.directory, glob))
        {
            found.forEach(files::add);
        }
        catch(NoSuchFileException e)
        {
            // Nothing was uploaded in parts yet
        }

        return files;
    }
}
