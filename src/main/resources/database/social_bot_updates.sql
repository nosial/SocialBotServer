create table if not exists social_bot_updates
(
    token_id  bigint                                                 not null comment 'The bot''s token',
    update_id bigint                                                 not null comment 'Rises within a bot''s queue',
    event_key varchar(255) character set utf8mb4 collate utf8mb4_bin not null comment 'Identifies the event, so one that is offered again is stored once',
    type      varchar(64) character set ascii collate ascii_bin      not null comment 'The type, such as chats.message',
    payload   longtext character set utf8mb4 collate utf8mb4_bin     not null comment 'The update without its id (JSON)',
    created   bigint                                                 not null comment 'When the update was stored (ms), which decides when it expires',
    primary key (token_id, update_id),
    constraint social_bot_updates_event
    unique (token_id, event_key),
    index social_bot_updates_created (created),
    constraint social_bot_updates_token
    foreign key (token_id) references social_bot_tokens (id)
    on delete cascade
    )
    engine = InnoDB comment 'The updates of bots, kept until an hour after they are confirmed or for a day'
