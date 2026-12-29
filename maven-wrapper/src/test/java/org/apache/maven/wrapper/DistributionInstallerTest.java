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

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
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
    void credentialsAreNotSentToAnotherPortEvenWhenItAsks() throws Exception {
        List<String> authHeaders = new CopyOnWriteArrayList<>();
        HttpServer other = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        other.createContext("/", exchange -> {
            authHeaders.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            exchange.getResponseHeaders().add("WWW-Authenticate", "Basic realm=\"other\"");
            exchange.sendResponseHeaders(401, -1);
            exchange.close();
        });
        HttpServer origin =
                redirectingTo("http://127.0.0.1:" + other.getAddress().getPort() + "/x.zip?signature=SECRET");
        other.start();
        origin.start();
        try {
            URI url =
                    URI.create("http://user:pw@127.0.0.1:" + origin.getAddress().getPort() + "/x.zip");
            IOException e = assertThrows(
                    IOException.class, () -> DistributionInstaller.download(url, tmp.resolve("x.zip"), "test"));
            assertTrue(e.getMessage().contains("HTTP 401"), e.getMessage());
            assertFalse(e.getMessage().contains("SECRET"), e.getMessage());
            assertEquals(Collections.singletonList("null"), authHeaders);
        } finally {
            origin.stop(0);
            other.stop(0);
        }
    }

    @Test
    void credentialsMayFollowOnlyToTheSameOriginOrItsHttpsUpgrade() {
        assertTrue(mayReceiveCredentials("https://repo/a", "https://REPO:443/b"));
        assertTrue(mayReceiveCredentials("http://repo/a", "https://repo/a"));
        assertFalse(mayReceiveCredentials("https://repo/a", "http://repo/a"));
        assertFalse(mayReceiveCredentials("https://repo/a", "https://repo:8443/a"));
        assertFalse(mayReceiveCredentials("http://repo:8080/a", "https://repo/a"));
        assertFalse(mayReceiveCredentials("https://repo/a", "https://cdn/a"));
    }

    @Test
    void credentialsAreNotSentToAUrlThatIsNotAValidUri() throws Exception {
        URI origin = URI.create("https://repo/a");
        assertTrue(DistributionInstaller.mayReceiveCredentials(origin, new URL("https://user:secret@repo/b")));
        // URI.create would throw an exception with the password in its message
        assertFalse(DistributionInstaller.mayReceiveCredentials(origin, new URL("https://user:SEC RET@repo/b")));
        assertFalse(DistributionInstaller.mayReceiveCredentials(origin, (URL) null));
    }

    @Test
    void environmentCredentialsAreOnlyForTheServerOfTheRepositoryUrl() {
        URI url = URI.create("https://repo/other/apache-maven-3.9.16-bin.zip");
        assertTrue(DistributionInstaller.isInRepository(url, null));
        assertTrue(DistributionInstaller.isInRepository(url, "https://repo/maven-central"));
        assertTrue(DistributionInstaller.isInRepository(url, "https://user:pw@REPO:443"));
        assertFalse(DistributionInstaller.isInRepository(url, "https://mirror/maven-central"));
        assertFalse(DistributionInstaller.isInRepository(url, "https://repo:8443/maven-central"));
        assertFalse(DistributionInstaller.isInRepository(URI.create("http://repo/a"), "https://repo/a"));
        assertFalse(DistributionInstaller.isInRepository(url, "file:///mirror"));
        assertFalse(DistributionInstaller.isInRepository(url, "//repo"));
        assertFalse(DistributionInstaller.isInRepository(url, "not a url"));
    }

    private static boolean mayReceiveCredentials(String origin, String target) {
        return DistributionInstaller.mayReceiveCredentials(URI.create(origin), URI.create(target));
    }

    @Test
    void redirectsToOtherProtocolsAreRefused() throws Exception {
        Path local = Files.write(tmp.resolve("local.zip"), new byte[] {1});
        HttpServer server = redirectingTo(local.toUri().toString().replace("file:///", "file://localhost/"));
        server.start();
        try {
            URI url = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/x.zip");
            IOException e = assertThrows(
                    IOException.class, () -> DistributionInstaller.download(url, tmp.resolve("x.zip"), "test"));
            assertTrue(e.getMessage().contains("Refusing the insecure redirect"), e.getMessage());
        } finally {
            server.stop(0);
        }
    }

    /** In a new JVM, as the trust store is read once. */
    @Test
    void redirectsFromHttpsToHttpAreRefused() throws Exception {
        AtomicInteger cleartextCalls = new AtomicInteger();
        HttpServer cleartext = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        cleartext.createContext("/", exchange -> {
            cleartextCalls.incrementAndGet();
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        HttpsServer server = httpsServer(selfSignedKeys());
        redirectTo(server, "http://localhost:" + cleartext.getAddress().getPort() + "/x.zip");
        cleartext.start();
        server.start();
        try {
            String output = runMain(
                    null,
                    "https://localhost:" + server.getAddress().getPort() + "/x.zip",
                    "-Djavax.net.ssl.trustStore=" + tmp.resolve("server.p12"),
                    "-Djavax.net.ssl.trustStorePassword=changeit");
            assertTrue(output.contains("Refusing the insecure redirect"), output);
            assertEquals(0, cleartextCalls.get());
        } finally {
            server.stop(0);
            cleartext.stop(0);
        }
    }

    @Test
    void malformedRedirectsFailWithoutPrintingThePassword() throws Exception {
        for (String location : new String[] {
            "https://user:SEC#RET@repo.invalid/x.zip",
            "https://user:SEC^RET@repo.invalid/x.zip",
            "https:/user:SECRET@repo.invalid/x.zip",
            "https:user:SECRET@repo.invalid/x.zip",
            "ftp:/user:SECRET@repo.invalid/x.zip",
        }) {
            HttpServer server = redirectingTo(location);
            server.start();
            try {
                URI url = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/x.zip");
                IOException e = assertThrows(
                        IOException.class, () -> DistributionInstaller.download(url, tmp.resolve("x.zip"), "test"));
                assertEquals("Invalid redirect from " + url, e.getMessage());
                assertNull(e.getCause());
            } finally {
                server.stop(0);
            }
        }
    }

    private static HttpServer redirectingTo(String location) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        redirectTo(server, location);
        return server;
    }

    private static void redirectTo(HttpServer server, String location) {
        server.createContext("/", exchange -> {
            exchange.getResponseHeaders().add("Location", location);
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
    }

    /** In a new JVM, as the JDK reads the property that allows Basic for tunnels once, and for the environment. */
    @Test
    void snapshotMetadataIsRequestedWithProxyCredentials() throws Exception {
        List<String> requests = new CopyOnWriteArrayList<>();
        try (ServerSocket proxy = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))) {
            Thread thread = new Thread(() -> {
                while (true) {
                    try (Socket socket = proxy.accept()) {
                        BufferedReader in = new BufferedReader(
                                new InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1));
                        String request = in.readLine();
                        String auth = null;
                        for (String line; (line = in.readLine()) != null && !line.isEmpty(); ) {
                            if (line.regionMatches(true, 0, "Proxy-Authorization: ", 0, 21)) {
                                auth = line.substring(line.indexOf(' ') + 1);
                            }
                        }
                        requests.add(request + " " + auth);
                        String status = auth == null
                                ? "407 Proxy Authentication Required\r\nProxy-Authenticate: Basic realm=\"proxy\""
                                : "502 Bad Gateway";
                        socket.getOutputStream()
                                .write(("HTTP/1.1 " + status + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                                        .getBytes(StandardCharsets.ISO_8859_1));
                    } catch (IOException e) {
                        return; // closed
                    }
                }
            });
            thread.setDaemon(true);
            thread.start();

            runMain(
                    "http://user:pw@127.0.0.1:" + proxy.getLocalPort(),
                    "https://repo.invalid/apache-maven/4.1.0-SNAPSHOT/apache-maven-4.1.0-SNAPSHOT-bin.zip");
        }
        assertTrue(requests.contains("CONNECT repo.invalid:443 HTTP/1.1 Basic dXNlcjpwdw=="), requests.toString());
    }

    @Test
    void invalidUrlsFailWithoutPrintingThePassword() throws Exception {
        for (String url : new String[] {
            "https://user:SEC^RET@repo.invalid/x.zip", "https://user:SEC#RET@repo.invalid/x.zip",
        }) {
            String message = assertThrows(IllegalArgumentException.class, () -> DistributionInstaller.parseUrl(url))
                    .getMessage();
            assertFalse(message.contains("SEC") || message.contains("RET"), message);
        }
        for (String url : new String[] {
            "https://user:SEC@RET@repo.invalid/x.zip", "https://user:SECRET@my_repo.invalid/x.zip",
        }) {
            String redacted = DistributionInstaller.redact(URI.create(url));
            assertTrue(redacted.matches("https://(my_)?repo\\.invalid/x\\.zip"), redacted);
        }
        for (String url : new String[] {
            "https://user:SECRET@repo.invalid/x.zip?mail=a@b.invalid&signature=SECRET",
            "https://repo.invalid/x.zip?mail=a@b.invalid&signature=SECRET",
            "https://user:SEC?RET@repo.invalid/x.zip",
        }) {
            assertEquals("https://...", DistributionInstaller.redact(URI.create(url)));
        }
        assertEquals(
                "https://repo.invalid/x.zip?...",
                DistributionInstaller.redact(URI.create("https://user:SECRET@repo.invalid/x.zip?signature=SECRET")));

        String output = runMain("http://user:SEC^RET@127.0.0.1:1", "https://repo.invalid/x.zip");
        assertTrue(output.contains("The proxy environment variable is not a valid URL"), output);
        assertFalse(output.contains("SEC") || output.contains("RET"), output);
    }

    @Test
    void environmentCredentialsAreNotSentToAnotherServerThanTheRepositoryUrl() throws Exception {
        List<String> authHeaders = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            authHeaders.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
        try {
            String repository = "http://127.0.0.1:" + server.getAddress().getPort();
            String url = repository + "/1-SNAPSHOT/apache-maven-1-SNAPSHOT-bin.zip";
            Map<String, String> env = new LinkedHashMap<>();
            env.put("MVNW_USERNAME", "user");
            env.put("MVNW_PASSWORD", "SECRET");
            env.put("MVNW_REPOURL", repository + "/maven");
            String output = runMainWithEnvironment(env, url);
            assertEquals(Collections.singleton("Basic dXNlcjpTRUNSRVQ="), new HashSet<>(authHeaders));
            assertFalse(output.contains("are not used for"), output);

            authHeaders.clear();
            env.put("MVNW_REPOURL", "https://repo.invalid/maven");
            output = runMainWithEnvironment(env, url);
            assertEquals(Collections.singleton("null"), new HashSet<>(authHeaders));
            assertEquals(2, output.split("are not used for 127.0.0.1", -1).length, output);
            assertFalse(output.contains("SECRET"), output);
        } finally {
            server.stop(0);
        }
    }

    private String runMain(String httpsProxy, String url, String... jvmOptions) throws Exception {
        return runMainWithEnvironment(
                httpsProxy == null ? Collections.emptyMap() : Collections.singletonMap("https_proxy", httpsProxy),
                url,
                jvmOptions);
    }

    /** Runs the installer, which must fail, in a new JVM and returns its output. */
    private String runMainWithEnvironment(Map<String, String> environment, String url, String... jvmOptions)
            throws Exception {
        Path output = tmp.resolve("output.txt");
        List<String> command = new ArrayList<>();
        command.add(Paths.get(System.getProperty("java.home"), "bin", "java").toString());
        command.addAll(Arrays.asList(jvmOptions));
        command.addAll(Arrays.asList(
                "-Duser.home=" + tmp,
                "-cp",
                Paths.get(DistributionInstaller.class
                                .getProtectionDomain()
                                .getCodeSource()
                                .getLocation()
                                .toURI())
                        .toString(),
                DistributionInstaller.class.getName(),
                url,
                tmp.resolve("home").toString(),
                "mvn",
                "test"));
        ProcessBuilder builder =
                new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile());
        Map<String, String> env = builder.environment();
        env.keySet()
                .removeAll(Arrays.asList(
                        "HTTPS_PROXY",
                        "https_proxy",
                        "NO_PROXY",
                        "no_proxy",
                        "JAVA_TOOL_OPTIONS",
                        "NETRC",
                        "MVNW_USERNAME",
                        "MVNW_PASSWORD",
                        "MVNW_REPOURL"));
        env.putAll(environment);
        env.put("MVNW_VERBOSE", "true"); // with stack traces
        Process process = builder.start();
        assertTrue(process.waitFor(60, TimeUnit.SECONDS));
        assertEquals(1, process.exitValue());
        return new String(Files.readAllBytes(output), StandardCharsets.UTF_8);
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

    /** A key pair for localhost, also in {@code server.p12}. */
    private KeyStore selfSignedKeys() throws Exception {
        Path keyStoreFile = tmp.resolve("server.p12");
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
            serverKeys.load(in, "changeit".toCharArray());
        }
        return serverKeys;
    }

    private static HttpsServer httpsServer(KeyStore serverKeys) throws Exception {
        KeyManagerFactory keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keyManagers.init(serverKeys, "changeit".toCharArray());
        SSLContext serverContext = SSLContext.getInstance("TLS");
        serverContext.init(keyManagers.getKeyManagers(), null, null);
        HttpsServer server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(serverContext));
        return server;
    }

    @Test
    void osTrustStoreIsUsedForCertificatesTheJdkDoesNotTrust() throws Exception {
        KeyStore serverKeys = selfSignedKeys();
        HttpsServer server = httpsServer(serverKeys);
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
