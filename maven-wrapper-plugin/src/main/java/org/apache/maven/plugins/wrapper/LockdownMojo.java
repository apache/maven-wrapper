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
package org.apache.maven.plugins.wrapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.wrapper.DistributionInstaller;

/**
 * Locks the installed wrapper down: records the SHA-256 and SHA-512 checksums of the Maven distribution and, for the
 * {@code bin} type, of {@code maven-wrapper.jar} in {@code .mvn/wrapper/maven-wrapper.properties}. From then on the
 * wrapper refuses to run anything else.
 * <p>
 * Run it after {@code wrapper:wrapper}. The files are downloaded the way the wrapper downloads them (same
 * {@code MVNW_REPOURL} or {@code MAVEN_REPO_CENTRAL}, proxy and credentials), the {@code bin} type's committed jar is
 * taken as it is.
 *
 * @since 3.4.0
 */
@Mojo(name = "lockdown", aggregator = true, requiresProject = false)
public class LockdownMojo extends AbstractMojo {
    private static final String[][] ALGORITHMS = {{"Sha256", "SHA-256"}, {"Sha512", "SHA-512"}};

    @Parameter(defaultValue = "${session}", readonly = true, required = true)
    private MavenSession session;

    @Override
    public void execute() throws MojoExecutionException {
        Path wrapperDir = Paths.get(session.getRequest().getBaseDirectory()).resolve(".mvn/wrapper");
        Path propertiesFile = wrapperDir.resolve("maven-wrapper.properties");
        if (!Files.isRegularFile(propertiesFile)) {
            throw new MojoExecutionException(propertiesFile + " does not exist, run wrapper:wrapper first.");
        }
        try {
            Properties properties = new Properties();
            try (InputStream in = Files.newInputStream(propertiesFile)) {
                properties.load(in);
            }
            Path jar = wrapperDir.resolve("maven-wrapper.jar");
            // wrappers older than 3.3.0 have no distributionType and were of the bin type
            String type = properties.getProperty("distributionType", Files.exists(jar) ? "bin" : "only-script");
            WrapperMojo.checkSupportedType(type);

            Map<String, String> sums = new LinkedHashMap<>();
            Path tmp = Files.createTempDirectory("maven-wrapper-lockdown");
            try {
                URI distribution = distributionUrl(
                        propertiesFile,
                        properties.getProperty("distributionUrl"),
                        System.getenv("MVNW_REPOURL"),
                        System.getenv("MAVEN_REPO_CENTRAL"));
                String path = distribution.getPath();
                if (path.substring(path.lastIndexOf('/') + 1).startsWith("maven-mvnd-")) {
                    getLog().warn("Not locking the mvnd distribution down: the wrapper downloads a platform specific"
                            + " zip, so it does not support checksums for mvnd.");
                } else if (!DistributionInstaller.resolveSnapshot(distribution, "lockdown")
                        .equals(distribution)) {
                    getLog().warn("Not locking the distribution down: " + path.substring(path.lastIndexOf('/') + 1)
                            + " always means the latest snapshot, so its checksum changes. Use a timestamped"
                            + " snapshot URL to lock it down.");
                } else {
                    getLog().info("Downloading " + DistributionInstaller.redact(distribution));
                    putChecksums(sums, "distribution", download(distribution, tmp.resolve("distribution.zip")));
                }

                if ("bin".equals(type)) {
                    if (!Files.isRegularFile(jar)) {
                        throw new MojoExecutionException(jar + " does not exist, run wrapper:wrapper first.");
                    }
                    // mvnw runs it to download the distribution
                    putChecksums(sums, "wrapper", jar);
                }
            } finally {
                for (Path file : new Path[] {tmp.resolve("distribution.zip"), tmp}) {
                    Files.deleteIfExists(file);
                }
            }

            updateProperties(propertiesFile, properties, sums);
        } catch (MojoExecutionException e) {
            throw e;
        } catch (Exception e) {
            throw new MojoExecutionException("Cannot lock the wrapper down: " + e.getMessage(), e);
        }
    }

    /**
     * The distribution URL as mvnw uses it: a path without scheme is relative to {@code .mvn/wrapper}, and
     * {@code MVNW_REPOURL} replaces what comes before {@code /org/apache/maven/}. Without it, {@code MAVEN_REPO_CENTRAL}
     * replaces the URL of Maven Central.
     */
    static URI distributionUrl(Path propertiesFile, String url, String mvnwRepoUrl, String mavenRepoCentral)
            throws MojoExecutionException {
        if (url == null || url.trim().isEmpty()) {
            throw new MojoExecutionException("distributionUrl is missing in " + propertiesFile);
        }
        url = url.trim();
        if (!url.contains("://") && !url.startsWith("file:")) {
            return propertiesFile
                    .toAbsolutePath()
                    .getParent()
                    .resolve(url)
                    .normalize()
                    .toUri();
        }
        int index = url.indexOf("/org/apache/maven/");
        if (mvnwRepoUrl != null && !mvnwRepoUrl.isEmpty()) {
            return DistributionInstaller.parseUrl(
                    index > 0 ? mvnwRepoUrl.replaceFirst("/+$", "") + url.substring(index) : url);
        }
        String central = WrapperMojo.DEFAULT_REPO_URL + "/";
        if (mavenRepoCentral != null && !mavenRepoCentral.isEmpty() && url.startsWith(central)) {
            return DistributionInstaller.parseUrl(
                    mavenRepoCentral.replaceFirst("/$", "") + "/" + url.substring(central.length()));
        }
        return DistributionInstaller.parseUrl(url);
    }

    private static Path download(URI url, Path destination) throws IOException {
        DistributionInstaller.download(url, destination, "maven-wrapper-plugin");
        return destination;
    }

    private static void putChecksums(Map<String, String> sums, String prefix, Path file) throws Exception {
        for (String[] algorithm : ALGORITHMS) {
            sums.put(prefix + algorithm[0] + "Sum", DistributionInstaller.checksum(file, algorithm[1]));
        }
    }

    /** Replaces the checksum lines, keeping every other line (and the comments) as it is. */
    private void updateProperties(Path propertiesFile, Properties current, Map<String, String> sums)
            throws IOException {
        List<String> lines = new ArrayList<>();
        for (String line : Files.readAllLines(propertiesFile, StandardCharsets.ISO_8859_1)) {
            int eq = line.indexOf('=');
            if (eq < 0 || !sums.containsKey(line.substring(0, eq).trim())) {
                lines.add(line);
            }
        }
        for (Map.Entry<String, String> sum : sums.entrySet()) {
            String old = current.getProperty(sum.getKey());
            if (old != null && !old.trim().equalsIgnoreCase(sum.getValue())) {
                getLog().warn(sum.getKey() + " changed from " + old.trim() + " to " + sum.getValue()
                        + ": make sure the new file is the one you expect.");
            }
            lines.add(sum.getKey() + "=" + sum.getValue());
            getLog().info("Locked " + sum.getKey() + "=" + sum.getValue());
        }
        Files.write(propertiesFile, lines, StandardCharsets.ISO_8859_1);
    }
}
