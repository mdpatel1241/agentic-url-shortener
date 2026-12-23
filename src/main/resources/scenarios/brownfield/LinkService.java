<<<<<<<
    public synchronized Link create(String url, String alias) {
=======
    public Link create(String url, String alias) {
        return create(url, alias, null);
    }

    /** Without a lifetime (null) the link never expires. */
    public synchronized Link create(String url, String alias, Long ttlSeconds) {
        require(ttlSeconds == null || ttlSeconds > 0 && ttlSeconds < 1_000_000_000, 400,
                "ttlSeconds must be a whole number from 1 to 999999999");
>>>>>>>
<<<<<<<
        save("create", new Link(code, url, clock.millis()));
=======
        long now = clock.millis();
        save("create", new Link(code, url, now, ttlSeconds == null ? null : now + ttlSeconds * 1000));
>>>>>>>
<<<<<<<
        Link link = get(code);
        try {
=======
        Link link = get(code);
        require(!link.expired(clock.millis()), 410, "this link has expired");
        try {
>>>>>>>
