package com.wuwa.config.manager.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public final class GameServerTest {
    @Test
    public void packageLookupAndPathsAreExact() {
        GameServer server = GameServer.fromPackageName("com.kurogame.mingchao.bilibili");
        assertEquals(GameServer.CHINA_BILIBILI, server);
        assertEquals(
                "/storage/emulated/0/Android/data/com.kurogame.mingchao.bilibili/files/UE4Game/Client/Client/Saved/Config/Android",
                server.getConfigDirectory());
        assertEquals(
                "/storage/emulated/0/Android/data/com.kurogame.mingchao.bilibili/files/UE4Game/Client",
                server.getClientDirectory());
        assertEquals(
                "/storage/emulated/0/Android/data/com.kurogame.mingchao.bilibili/files",
                server.getFilesDirectory());
        assertNull(GameServer.fromPackageName("not.a.game"));
    }

    @Test
    public void everyServerBuildsItsOwnClientDirectory() {
        for (GameServer server : GameServer.values()) {
            assertEquals(
                    "/storage/emulated/0/Android/data/" + server.getPackageName()
                            + "/files/UE4Game/Client",
                    server.getClientDirectory());
            assertEquals(
                    "/storage/emulated/0/Android/data/" + server.getPackageName() + "/files",
                    server.getFilesDirectory());
        }
    }
}
