# HTTPS test scope

Run bash build.sh to compile the Android app and run the synthetic Java tests. The default suite uses no live websites. The optional TransportIntegrationTest loopback case uses local temporary certificates. Never disable certificate checks or install fixture trust anchors on the phone.

The URL cases in NavigationTest.java include samples adapted from the [web-platform-tests URL dataset](https://github.com/web-platform-tests/wpt/blob/master/url/resources/urltestdata.json) with SHA-256 3a3b289969b327a7801c62cc05001a441bb4b8acd64ef33c4b8b761f04640af3. License terms are in [tests/WPT-LICENSE.md](../tests/WPT-LICENSE.md). The supported HTTPS subset deliberately rejects many valid web URLs.
