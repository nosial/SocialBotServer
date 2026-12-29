create table if not exists social_bot_tokens
(
    id         bigint                                           not null auto_increment comment 'Identifies the bot''s session and updates, and stays the same when the token is replaced'
    primary key,
    token_hash char(43) character set ascii collate ascii_bin   not null comment 'The hash of the token (base64url); the token itself is never stored',
    key_hash   char(43) character set ascii collate ascii_bin   not null comment 'The hash of the key file''s signing key (base64url)',
    bot_key    mediumtext character set ascii collate ascii_bin not null comment 'The key file, sealed with the server internal key (base64url)',
    confirmed  bigint default 0                                 not null comment 'The last update the bot confirmed',
    created    bigint                                           not null comment 'When the token was created (ms)',
    constraint token_hash
    unique (token_hash),
    constraint key_hash
    unique (key_hash)
    )
    engine = InnoDB comment 'The tokens bots use instead of their key files, one per key'
