<<<<<<<
        Link link = links.create(body.path("url").asText(), body.path("alias").asText(null));
=======
        JsonNode ttl = body.path("ttlSeconds");
        if (!ttl.isMissingNode() && !ttl.isNull() && !ttl.canConvertToExactIntegral()) {
            throw new LinkException(400, "ttlSeconds must be a whole number");
        }
        Link link = links.create(body.path("url").asText(), body.path("alias").asText(null),
                ttl.isNumber() ? ttl.asLong() : null);
>>>>>>>
