# SSLitematica

Shows `.litematic` builds in the world as ghost blocks, so you can build from them. Only the server needs this mod:
players join with a normal Minecraft client. Everyone has their own blueprint, and nobody else sees it.

## Put it on a server

You need a Fabric server for Minecraft 26.3, Java 25 and [Fabric API](https://modrinth.com/mod/fabric-api).

1. Stop the server and make a backup.
2. Put `sslitematica-1.0.0.jar` in the `mods` folder, next to Fabric API. Polymer is already inside.
3. Start the server once. It creates the folder `config/sslitematica`.
4. Only operators can use blueprints. To let everyone in, set `who-can-use=everyone` in
   `config/sslitematica/settings.properties` and restart.
5. Put `.litematic` files in `config/sslitematica/schematics`. They show up in the game by themselves.

### Uploading from the game

Players can also upload files through a web page. At first only the computer that runs the server can open it.
For other players, change `config/sslitematica/upload.properties` and restart:

- `listen-on=0.0.0.0`
- `address=http://` followed by the address of your server and `:8124`
- open TCP port 8124 in your firewall and router

Every player gets a secret link that stops working when they leave. The connection isn't encrypted,
so only open the port on a server for people you trust.

## Use it

Type `/blueprint` for a window with all blueprints. Click one to load it, then use `/blueprint stick`.

| With the stick | While you carry the build | After you put it down |
|---|---|---|
| Right-click | Put it down | Pick it up |
| Sneak + right-click | Rotate | Next layer |
| Sneak + left-click | | Previous layer |

| Command | What it does |
|---|---|
| `/blueprint load <file>` | Loads a file |
| `/blueprint place` | Puts the lowest corner where you stand |
| `/blueprint move <blocks> [direction]` | Moves it the way you face, or in a direction |
| `/blueprint rotate` | Turns it a quarter |
| `/blueprint layer <number>` | Shows that layer, counting from 0 |
| `/blueprint view layer`, `whole` or `outline` | Shows one layer, the whole build or only its edges |
| `/blueprint outline` | Turns the edges of the whole build on or off |
| `/blueprint materials` | Opens a checklist of what you need |
| `/blueprint clear` | Removes your blueprint |

While you build a layer, a ghost is a missing block, a red box is a wrong block, and an orange box is a block that
shouldn't be there. Leaving the server or restarting it clears your blueprint, but not the files.

## Build it yourself

You need Java 25. Run `./gradlew build`; the jar ends up in `build/libs`.

## License

CC0, see [LICENSE](LICENSE).
