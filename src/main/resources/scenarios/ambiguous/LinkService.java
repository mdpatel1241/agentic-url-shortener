<<<<<<<
    private static final ObjectMapper JSON = new ObjectMapper();
=======
    private static final String PUBLIC_NAME = "(?i)([a-z0-9-]+\\.)+[a-z][a-z0-9-]*";
    private static final ObjectMapper JSON = new ObjectMapper();
>>>>>>>
<<<<<<<
"url must be a complete http or https address");
=======
"url must be a complete http or https address");
        require(URI.create(url).getHost().matches(PUBLIC_NAME), 422, "only public domain names are allowed");
>>>>>>>
