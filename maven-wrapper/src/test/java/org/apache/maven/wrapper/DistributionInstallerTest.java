/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.maven.wrapper;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipOutputStream;

import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DistributionInstallerTest {
    @TempDir
    Path tmp;

    @Test
    void credentialsAreNotSentToRedirectTargetOnAnotherHost() throws Exception {
        List<String> authHeaders = new ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();
        server.createContext("/repo", exchange -> {
            authHeaders.add("repo:" + exchange.getRequestHeaders().getFirst("Authorization"));
            // same server, other host name: like a repository redirecting to a CDN
            exchange.getResponseHeaders().add("Location", "http://127.0.0.1:" + port + "/cdn");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/cdn", exchange -> {
            authHeaders.add("cdn:" + exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] body = "content".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        try {
            Path file = tmp.resolve("file");
            DistributionInstaller.download(URI.create("http://user:pw@localhost:" + port + "/repo"), file, "test");

            assertEquals("content", new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
            assertEquals(2, authHeaders.size());
            assertEquals("repo:Basic dXNlcjpwdw==", authHeaders.get(0));
            assertEquals("cdn:null", authHeaders.get(1));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void netrcMachineEntryWinsOverDefaultAndMacrosAreSkipped() throws Exception {
        Path netrc = tmp.resolve(".netrc");
        Files.write(
                netrc,
                ("# comment\n"
                                + "machine other.example login nope password nope\n"
                                + "macdef init\n"
                                + "machine repo.example login trap password trap\n"
                                + "\n"
                                + "machine REPO.example\n"
                                + "  login alice account x\n"
                                + "  password s3cret\n"
                                + "default login anon password guest\n")
                        .getBytes(StandardCharsets.UTF_8));

        java.net.PasswordAuthentication auth = DistributionInstaller.netrc(netrc, "repo.example");
        assertEquals("alice", auth.getUserName());
        assertEquals("s3cret", new String(auth.getPassword()));
        assertEquals(
                "anon", DistributionInstaller.netrc(netrc, "elsewhere.example").getUserName());
        assertNull(DistributionInstaller.netrc(tmp.resolve("missing"), "repo.example"));

        Files.write(
                netrc,
                "machine repo.example login \"bob smith\" password \"p a#s\\\"s\\\\\\t\" # comment\n"
                        .getBytes(StandardCharsets.UTF_8));
        auth = DistributionInstaller.netrc(netrc, "repo.example");
        assertEquals("bob smith", auth.getUserName());
        assertEquals("p a#s\"s\\\t", new String(auth.getPassword()));

        Files.write(netrc, "machine repo.example login bob password \"open".getBytes(StandardCharsets.UTF_8));
        assertNull(DistributionInstaller.netrc(netrc, "repo.example"));
    }

    @Test
    void httpErrorFailsWithoutLeakingCredentials() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
        try {
            URI url = URI.create(
                    "http://user:secret@127.0.0.1:" + server.getAddress().getPort() + "/x.zip");
            IOException e = assertThrows(
                    IOException.class, () -> DistributionInstaller.download(url, tmp.resolve("x.zip"), "test"));
            assertTrue(e.getMessage().contains("HTTP 404"), e.getMessage());
            assertFalse(e.getMessage().contains("secret"), e.getMessage());
            assertFalse(Files.exists(tmp.resolve("x.zip")));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void transientErrorsAreRetriedOthersAreNot() throws Exception {
        AtomicInteger flakyCalls = new AtomicInteger();
        AtomicInteger missingCalls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/flaky", exchange -> {
            if (flakyCalls.incrementAndGet() == 1) {
                exchange.sendResponseHeaders(503, -1);
                exchange.close();
                return;
            }
            byte[] body = "content".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.createContext("/missing", exchange -> {
            missingCalls.incrementAndGet();
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            Path file = tmp.resolve("file");
            DistributionInstaller.download(URI.create(base + "/flaky"), file, "test");
            assertEquals("content", new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
            assertEquals(2, flakyCalls.get());

            assertThrows(
                    IOException.class,
                    () -> DistributionInstaller.download(URI.create(base + "/missing"), tmp.resolve("x"), "test"));
            assertEquals(1, missingCalls.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void osTrustStoreIsUsedForCertificatesTheJdkDoesNotTrust() throws Exception {
        Path keyStoreFile = tmp.resolve("server.p12");
        char[] password = "changeit".toCharArray();
        Process keytool = new ProcessBuilder(
                        Paths.get(System.getProperty("java.home"), "bin", "keytool")
                                .toString(),
                        "-genkeypair",
                        "-keyalg",
                        "RSA",
                        "-alias",
                        "server",
                        "-dname",
                        "CN=localhost",
                        "-ext",
                        "SAN=dns:localhost,ip:127.0.0.1",
                        "-validity",
                        "1",
                        "-storetype",
                        "PKCS12",
                        "-keystore",
                        keyStoreFile.toString(),
                        "-storepass",
                        "changeit",
                        "-keypass",
                        "changeit")
                .inheritIO()
                .start();
        assertEquals(0, keytool.waitFor());
        KeyStore serverKeys = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(keyStoreFile)) {
            serverKeys.load(in, password);
        }
        KeyManagerFactory keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keyManagers.init(serverKeys, password);
        SSLContext serverContext = SSLContext.getInstance("TLS");
        serverContext.init(keyManagers.getKeyManagers(), null, null);
        HttpsServer server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(serverContext));
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        try {
            URL url = new URL("https://localhost:" + server.getAddress().getPort() + "/");
            // the JDK alone does not trust the self-signed certificate, like a company CA...
            HttpsURLConnection jdkOnly = (HttpsURLConnection) url.openConnection();
            assertThrows(SSLHandshakeException.class, jdkOnly::getResponseCode);

            // ...but it is trusted once the OS trust store holds it
            KeyStore os = KeyStore.getInstance(KeyStore.getDefaultType());
            os.load(null, null);
            os.setCertificateEntry("company-ca", serverKeys.getCertificate("server"));
            HttpsURLConnection withOs = (HttpsURLConnection) url.openConnection();
            withOs.setSSLSocketFactory(DistributionInstaller.sslSocketFactory(os));
            assertEquals(200, withOs.getResponseCode());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void snapshotIsResolvedToTheLatestTimestampedFile() throws Exception {
        List<String> requests = new ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requests.add(path);
            byte[] body = null;
            if (path.equals("/repo/org/apache/maven/apache-maven/4.1.0-SNAPSHOT/maven-metadata.xml")) {
                body = ("<metadata><versioning><snapshotVersions>"
                                + "<snapshotVersion><extension>pom</extension><value>4.1.0-20250101.000000-1</value>"
                                + "</snapshotVersion>"
                                + "<snapshotVersion><classifier>bin</classifier><extension>zip</extension>"
                                + "<value>4.1.0-20250710.120440-2</value></snapshotVersion>"
                                + "</snapshotVersions></versioning></metadata>")
                        .getBytes(StandardCharsets.UTF_8);
            } else if (path.endsWith("/apache-maven-4.1.0-20250710.120440-2-bin.zip")) {
                body = "zip".getBytes(StandardCharsets.UTF_8);
            }
            if (body == null) {
                exchange.sendResponseHeaders(404, -1);
            } else {
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        server.start();
        try {
            String dir = "http://127.0.0.1:" + server.getAddress().getPort()
                    + "/repo/org/apache/maven/apache-maven/4.1.0-SNAPSHOT/";
            Path file = tmp.resolve("file");
            DistributionInstaller.download(URI.create(dir + "apache-maven-4.1.0-SNAPSHOT-bin.zip"), file, "test");
            assertEquals("zip", new String(Files.readAllBytes(file), StandardCharsets.UTF_8));

            // timestamped snapshots and releases are used as they are, without asking for metadata
            requests.clear();
            URI timestamped = URI.create(dir + "apache-maven-4.1.0-20250710.120440-2-bin.zip");
            assertEquals(timestamped, DistributionInstaller.resolveSnapshot(timestamped, "test"));
            assertEquals(Collections.emptyList(), requests);

            // no metadata, e.g. a plain web server: the URL is used as it is
            URI noMetadata = URI.create(dir.replace("/repo/", "/web/") + "apache-maven-4.1.0-SNAPSHOT-bin.zip");
            assertEquals(noMetadata, DistributionInstaller.resolveSnapshot(noMetadata, "test"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void installAcceptsArchivesWithoutBaseDirectoryAndRejectsOtherFormats() throws Exception {
        Path zip = tmp.resolve("maven.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            out.putNextEntry(new ZipEntry("bin/mvn"));
            out.closeEntry();
            out.putNextEntry(new ZipEntry("lib/maven-core.jar"));
            out.closeEntry();
        }
        Path mavenHome = tmp.resolve("dists/maven/abc");
        DistributionInstaller.install(zip.toUri(), mavenHome, "mvn", "test", Collections.emptyMap());
        assertTrue(Files.isRegularFile(mavenHome.resolve("bin/mvn")));
        assertTrue(Files.isRegularFile(mavenHome.resolve("lib/maven-core.jar")));

        Path tarGz = tmp.resolve("apache-maven-1.0-bin.tar.gz");
        Files.write(tarGz, new byte[] {0x1f, (byte) 0x8b, 0});
        IOException e = assertThrows(
                IOException.class,
                () -> DistributionInstaller.install(
                        tarGz.toUri(), tmp.resolve("dists/other/abc"), "mvn", "test", Collections.emptyMap()));
        assertTrue(e.getMessage().contains("is not a zip file"), e.getMessage());
    }

    @Test
    void unzipRejectsEntriesOutsideTheTargetDirectory() throws Exception {
        Path zipSlip = Paths.get(
                getClass().getClassLoader().getResource("zip-slip.zip").toURI());
        Path dest = tmp.resolve("unpacked");
        // its second entry is ../../(...)/tmp/evil.txt
        assertThrows(ZipException.class, () -> DistributionInstaller.unzip(zipSlip, dest));
    }

    @Test
    void noProxyMatchesHostAndSubdomainsLikeCurl() {
        assertTrue(DistributionInstaller.isNoProxy("repo.example.com", "localhost, example.com"));
        assertTrue(DistributionInstaller.isNoProxy("example.com", ".example.com"));
        assertTrue(DistributionInstaller.isNoProxy("Repo.Example.com", "*.example.com"));
        assertTrue(DistributionInstaller.isNoProxy("anything", "*"));
        assertFalse(DistributionInstaller.isNoProxy("badexample.com", "example.com"));
        assertFalse(DistributionInstaller.isNoProxy("example.com", ""));
        assertFalse(DistributionInstaller.isNoProxy("example.com", null));
    }

    @Test
    void installVerifiesUnpacksAndMovesTheDistribution() throws Exception {
        Path zip = tmp.resolve("apache-maven-1.0-bin.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            // the directory name differs from the zip name, like timestamped snapshots
            out.putNextEntry(new ZipEntry("apache-maven-1.0-SNAPSHOT/bin/mvn"));
            out.write("#!/bin/sh\n".getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        Path mavenHome = tmp.resolve("dists/apache-maven-1.0/abc");

        Map<String, String> checksums = new LinkedHashMap<>();
        checksums.put("distributionSha256Sum", digest("SHA-256", zip));
        checksums.put("distributionSha512Sum", "00");
        IOException e = assertThrows(
                IOException.class,
                () -> DistributionInstaller.install(zip.toUri(), mavenHome, "mvn", "test", checksums));
        assertTrue(e.getMessage().contains("Failed to validate Maven distribution SHA-512"), e.getMessage());
        assertTrue(e.getMessage().contains("distributionSha512Sum property"), e.getMessage());
        assertFalse(Files.exists(mavenHome));

        checksums.put("distributionSha512Sum", digest("SHA-512", zip));
        DistributionInstaller.install(zip.toUri(), mavenHome, "mvn", "test", checksums);
        assertTrue(Files.isRegularFile(mavenHome.resolve("bin/mvn")));
        assertTrue(Files.isRegularFile(mavenHome.resolve("mvnw.url")));
        if (mavenHome.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            assertTrue(Files.isExecutable(mavenHome.resolve("bin/mvn")));
        }
        // no temp leftovers next to the installed distribution
        assertEquals(1, Files.list(mavenHome.getParent()).count());
    }

    @Test
    void settingsXmlFirstActiveProxyWithInterpolationAndNonProxyHosts() throws Exception {
        System.setProperty("mvnw.test.proxyPassword", "p&ss");
        try {
            Path settings = tmp.resolve("settings.xml");
            Files.write(
                    settings,
                    ("<settings xmlns=\"http://maven.apache.org/SETTINGS/1.0.0\"><proxies>"
                                    + "<proxy><id>off</id><active>false</active><host>inactive</host></proxy>"
                                    + "<proxy><id>on</id><protocol>http</protocol><host>proxy.example.com</host>"
                                    + "<port>3128</port><username>u</username>"
                                    + "<password>${mvnw.test.proxyPassword}</password>"
                                    + "<nonProxyHosts>*.internal|localhost</nonProxyHosts></proxy>"
                                    + "</proxies></settings>")
                            .getBytes(StandardCharsets.UTF_8));

            DistributionInstaller.SettingsProxy proxy = DistributionInstaller.SettingsProxy.read(settings);

            assertEquals("proxy.example.com", proxy.host);
            assertEquals(3128, proxy.port);
            assertEquals("u", proxy.username);
            assertEquals("p&ss", proxy.password);
            assertTrue(proxy.excludes("repo.internal"));
            assertTrue(proxy.excludes("LOCALHOST"));
            assertFalse(proxy.excludes("repo.maven.apache.org"));
        } finally {
            System.clearProperty("mvnw.test.proxyPassword");
        }
    }

    @Test
    void settingsXmlEncryptedProxyPasswordIsNotUsed() throws Exception {
        Path settings = tmp.resolve("settings.xml");
        Files.write(
                settings,
                ("<settings><proxies><proxy><host>proxy</host><username>u</username>"
                                + "<password>{COQLCE6DU6GtcS5P=}</password></proxy></proxies></settings>")
                        .getBytes(StandardCharsets.UTF_8));

        DistributionInstaller.SettingsProxy proxy = DistributionInstaller.SettingsProxy.read(settings);

        assertEquals("proxy", proxy.host);
        assertEquals(8080, proxy.port);
        assertNull(proxy.username);
    }

    private static String digest(String algorithm, Path file) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (byte b : java.security.MessageDigest.getInstance(algorithm).digest(Files.readAllBytes(file))) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
