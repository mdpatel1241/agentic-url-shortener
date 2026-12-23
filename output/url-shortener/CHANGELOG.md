# Changelog

## Create the URL shortener service

- A link can be created, followed, counted and deleted
- Links and clicks survive a restart, even after a half-written line
- Codes have 7 characters and never repeat, even after a restart
- Bad addresses and used aliases are refused
- Managing links needs the API key if one is set
- Every error has the same JSON format and shows no internal details

## Add an optional lifetime to links

- A link works until its lifetime ends and gives 410 from that exact moment
- A lifetime below one second is refused
- Links saved by the old version still work
- Existing behaviour is unchanged

## Protect the service against abuse

- Links to local or private addresses are refused
- A client that creates too many links has to wait, other clients do not
- Creating links is limited, following them is not
