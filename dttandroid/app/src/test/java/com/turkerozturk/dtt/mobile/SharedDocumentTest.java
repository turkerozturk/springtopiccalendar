package com.turkerozturk.dtt.mobile;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.Test;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import static com.turkerozturk.dtt.mobile.Json.obj;
import static org.junit.Assert.*;

public class SharedDocumentTest {
    @Test public void namesAreReadableAndDoNotRequireAnExtension() {
        assertEquals("Çağrı (1) + %2F.zip",SharedDocument.filename("\u200eÇağrı (1) + %2F.zip","file"));
        assertEquals("binary",SharedDocument.filename("binary","file"));
        assertEquals("file",SharedDocument.filename("..","file"));
        assertEquals("ab_cd_ef",SharedDocument.filename("ab/cd\\ef","file"));
        assertTrue(SharedDocument.filename("a".repeat(400)+".txt","file").endsWith(".txt"));
    }

    @Test public void limitsApplyToBytesReadFromUnknownLengthStreams() throws Exception {
        var data = new byte[65537];
        new java.util.Random(6).nextBytes(data);
        var out = new ByteArrayOutputStream();
        assertEquals(data.length,SharedDocument.copy(new ByteArrayInputStream(data),out,data.length,Issue.TOO_LARGE));
        assertArrayEquals(data,out.toByteArray());
        assertEquals("SERVER_SIZE",assertThrows(IllegalArgumentException.class,() ->
                SharedDocument.copy(new ByteArrayInputStream(data),out,data.length-1,Issue.SERVER_SIZE)).getMessage());
        assertEquals("TRANSFER_EMPTY",assertThrows(IllegalArgumentException.class,() ->
                SharedDocument.copy(new ByteArrayInputStream(new byte[0]),out,1,Issue.TOO_LARGE)).getMessage());
    }

    @Test public void authenticatedUploadUsesMeasuredLengthAndKeepsNamesOutOfTheUrl() throws Exception {
        String id="abcdef0123456789abcdef0123456789";
        var cache = Files.createTempDirectory("share-test");
        try (var server = new MockWebServer()) {
            server.start(java.net.InetAddress.getByName("127.0.0.1"),0);
            var api = new MobileApi(obj("url","http://127.0.0.1:"+server.getPort(),"http",true,"database",id,"token",id));
            server.enqueue(new MockResponse().setHeader("Content-Type","application/json").setBody(
                    obj("version",1,"database",id,"zone","Europe/Istanbul","transferMaxMiB",2).toString()));
            api.test();
            server.takeRequest();
            assertEquals(2,api.serverMiB());
            server.enqueue(new MockResponse().setBody("{\"id\":\"ok\"}"));
            String text = "İstanbul\n".repeat(10000);
            new SharedDocument(text).upload(null,cache.toFile(),api,100);
            var req = server.takeRequest();
            assertEquals("/api/mobile/v1/transfer/file",req.getPath());
            assertEquals("DTT.txt",new String(Base64.getUrlDecoder().decode(req.getHeader("X-DTT-Filename")),StandardCharsets.UTF_8));
            assertEquals("application/octet-stream",req.getHeader("Content-Type"));
            assertEquals(text,req.getBody().readUtf8());
            assertEquals("TOO_LARGE",assertThrows(IllegalArgumentException.class,() ->
                    new SharedDocument(text.repeat(12)).upload(null,cache.toFile(),api,1)).getMessage());
            assertEquals(2,server.getRequestCount());
            server.enqueue(new MockResponse().setResponseCode(400).setHeader("X-DTT-Transfer-Error","length"));
            assertEquals(Issue.TRANSFER_LENGTH,assertThrows(MobileApi.Failure.class,() ->
                    new SharedDocument(text).upload(null,cache.toFile(),api,2)).issue);
        } finally {
            Files.delete(cache);
        }
    }
}
