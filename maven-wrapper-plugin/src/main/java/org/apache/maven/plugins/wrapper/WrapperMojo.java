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

import javax.inject.Inject;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.apache.maven.Maven;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.eclipse.aether.RepositorySystem;
import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.resolution.ArtifactRequest;
import org.eclipse.aether.resolution.ArtifactResolutionException;
import org.eclipse.aether.resolution.ArtifactResult;
import org.eclipse.aether.resolution.VersionRangeRequest;
import org.eclipse.aether.resolution.VersionRangeResolutionException;
import org.eclipse.aether.util.repository.AuthenticationBuilder;
import org.eclipse.aether.util.version.GenericVersionScheme;
import org.eclipse.aether.version.InvalidVersionSpecificationException;
import org.eclipse.aether.version.Version;
import org.eclipse.aether.version.VersionConstraint;

import static org.apache.maven.shared.utils.logging.MessageUtils.buffer;

/**
 * Unpacks the maven-wrapper distribution files to the current project source tree.
 *
 * @since 3.0.0
 */
@Mojo(name = "wrapper", aggregator = true, requiresProject = false)
public class WrapperMojo extends AbstractMojo {
    private static final String MVNW_REPOURL = "MVNW_REPOURL";

    // Repo ID is constant: maven distro always come from maven central
    protected static final String DEFAULT_REPO_ID = "central";
    // Repo URL may be altered (by env var or by user mirror settings)
    protected static final String DEFAULT_REPO_URL = "https://repo.maven.apache.org/maven2";

    // CONFIGURATION PARAMETERS

    /**
     * The version of Maven to require, default value is the Runtime version of Maven.
     * Can be any valid release above 2.0.9, or a version constraint such as {@code [3.9,4)}: the highest release
     * it matches is then looked up in the repository the distribution is downloaded from.
     *
     * @since 3.0.0
     * @see <a href="https://maven.apache.org/pom.html#Dependency_Version_Requirement_Specification">Dependency Version Requirement Specification</a>
     */
    @Parameter(property = "maven")
    private String mavenVersion;

    /**
     * The version of Maven Daemon to require.
     *
     * @since 3.2.0
     */
    @Parameter(property = "mvnd")
    private String mvndVersion;

    /**
     * The Maven Wrapper distribution type.
     * <p>
     * Options are:
     *
     * <dl>
     *   <dt>only-script (default)</dt>
     *   <dd>only the mvnw/mvnw.cmd scripts: they compile the downloader they contain, which needs a JDK - since 3.2.0</dd>
     *   <dt>bin</dt>
     *   <dd>the same scripts, plus the downloader pre-built in .mvn/wrapper/maven-wrapper.jar, so a JRE is enough</dd>
     * </dl>
     *
     * The {@code script} and {@code source} types are not supported anymore: use {@code only-script} instead.
     *
     * If {@code -Dtype={type}} is not explicitly provided, then {@code distributionType} from
     * {@code .mvn/wrapper/maven-wrapper.properties} is used, if it exists.
     * Otherwise, {@code only-script} is used as the default distribution type.
     * <p>
     * This value will be used as the classifier of the downloaded file.
     *
     * @since 3.0.0
     */
    @Parameter(property = "type")
    private String distributionType;

    /**
     * Include <code>mvnwDebug*</code> scripts?
     *
     * @since 3.0.0
     */
    @Parameter(defaultValue = "false", property = "includeDebug")
    private boolean includeDebugScript;

    /**
     * The expected SHA-256 checksum of the <i>maven-wrapper.jar</i> that is
     * used to load the configured Maven distribution.
     *
     * @since 3.2.0
     */
    @Parameter(property = "wrapperSha256Sum")
    private String wrapperSha256Sum;

    /**
     * The expected SHA-512 checksum of the <i>maven-wrapper.jar</i> that is
     * to be used to load Maven distribution.
     *
     * @since 3.4.0
     */
    @Parameter(property = "wrapperSha512Sum")
    private String wrapperSha512Sum;

    /**
     * The expected SHA-256 checksum of the Maven distribution that is
     * executed by the installed wrapper.
     *
     * @since 3.2.0
     */
    @Parameter(property = "distributionSha256Sum")
    private String distributionSha256Sum;

    /**
     * The expected SHA-512 checksum of the Maven distribution that is
     * executed by the installed wrapper.
     *
     * @since 3.4.0
     */
    @Parameter(property = "distributionSha512Sum")
    private String distributionSha512Sum;

    /**
     * Not supported anymore, ignored: to download the Maven distribution again, delete it from
     * {@code ~/.m2/wrapper/dists}.
     *
     * @since 3.2.0
     * @deprecated ignored, the wrapper scripts do not support it anymore
     */
    @Deprecated
    @Parameter(defaultValue = "false", property = "alwaysDownload")
    private boolean alwaysDownload;

    /**
     * Not supported anymore, ignored.
     *
     * @since 3.2.0
     * @deprecated ignored, the wrapper scripts do not support it anymore
     */
    @Deprecated
    @Parameter(defaultValue = "false", property = "alwaysUnpack")
    private boolean alwaysUnpack;

    /**
     * The URL to download the Maven distribution from.
     * If not specified, the URL will be constructed based on the Maven version
     * and repository URL.
     *
     * @since 3.3.0
     */
    @Parameter(property = "distributionUrl")
    private String distributionUrl;

    // CONSTANTS

    private static final String WRAPPER_DISTRIBUTION_GROUP_ID = "org.apache.maven.wrapper";

    private static final String WRAPPER_DISTRIBUTION_ARTIFACT_ID = "maven-wrapper-distribution";

    private static final String WRAPPER_DISTRIBUTION_EXTENSION = "zip";

    private static final String WRAPPER_DIR = ".mvn/wrapper";

    private static final String WRAPPER_PROPERTIES_FILENAME = "maven-wrapper.properties";

    private static final String DISTRIBUTION_TYPE_PROPERTY_NAME = "distributionType";

    private static final String TYPE_ONLY_SCRIPT = "only-script";

    private static final String DEFAULT_DISTRIBUTION_TYPE = TYPE_ONLY_SCRIPT;

    // COMPONENTS

    @Parameter(readonly = true, defaultValue = "${repositorySystemSession}")
    private RepositorySystemSession repositorySystemSession;

    @Inject
    private MavenSession session;

    @Inject
    private RepositorySystem repositorySystem;

    @Override
    public void execute() throws MojoExecutionException {
        final Path baseDir = Paths.get(session.getRequest().getBaseDirectory());
        final Path wrapperDir = baseDir.resolve(WRAPPER_DIR);

        if (distributionType == null) {
            distributionType = determineDistributionType(wrapperDir);
        }

        checkSupportedType(distributionType);
        if (alwaysDownload || alwaysUnpack) {
            getLog().warn("alwaysDownload and alwaysUnpack are not supported anymore and ignored: to download the"
                    + " Maven distribution again, delete it from ~/.m2/wrapper/dists.");
        }

        mavenVersion = resolveMavenVersion(
                getVersion(mavenVersion, Maven.class, "org.apache.maven/maven-core"), getRepository());
        String wrapperVersion = getVersion(null, this.getClass(), "org.apache.maven.plugins/maven-wrapper-plugin");

        final Artifact artifact = downloadWrapperDistribution(wrapperVersion);

        createDirectories(wrapperDir);
        cleanup(wrapperDir);
        unpack(artifact, baseDir);
        replaceProperties(wrapperVersion, wrapperDir);
    }

    static void checkSupportedType(String type) throws MojoExecutionException {
        if ("script".equals(type) || "source".equals(type)) {
            throw new MojoExecutionException("maven-wrapper type=" + type + " is not supported anymore. Please use"
                    + " -Dtype=" + TYPE_ONLY_SCRIPT + " instead: it needs no binary files either, or -Dtype=bin"
                    + " to keep maven-wrapper.jar so that a JRE is enough to download Maven.");
        }
    }

    private String determineDistributionType(final Path wrapperDir) {
        final String typeFromMavenWrapperProperties = distributionTypeFromExistingMavenWrapperProperties(wrapperDir);
        if (typeFromMavenWrapperProperties != null) {
            return typeFromMavenWrapperProperties;
        }

        return DEFAULT_DISTRIBUTION_TYPE;
    }

    private String distributionTypeFromExistingMavenWrapperProperties(final Path wrapperDir) {
        final Path mavenWrapperProperties = wrapperDir.resolve(WRAPPER_PROPERTIES_FILENAME);
        try (InputStream inputStream = Files.newInputStream(mavenWrapperProperties)) {
            Properties properties = new Properties();
            properties.load(inputStream);
            return properties.getProperty(DISTRIBUTION_TYPE_PROPERTY_NAME);
        } catch (IOException e) {
            return null;
        }
    }

    private void createDirectories(Path dir) throws MojoExecutionException {
        try {
            Files.createDirectories(dir);
        } catch (IOException ioe) {
            throw new MojoExecutionException(ioe.getMessage(), ioe);
        }
    }

    private void cleanup(Path wrapperDir) throws MojoExecutionException {
        try (DirectoryStream<Path> dsClass = Files.newDirectoryStream(wrapperDir, "*.class")) {
            for (Path file : dsClass) {
                // Cleanup old compiled *.class
                Files.deleteIfExists(file);
            }
            Files.deleteIfExists(wrapperDir.resolve("MavenWrapperDownloader.java"));
            Files.deleteIfExists(wrapperDir.resolve("maven-wrapper.jar"));
        } catch (IOException ioe) {
            throw new MojoExecutionException(ioe.getMessage(), ioe);
        }
    }

    private Artifact downloadWrapperDistribution(String wrapperVersion) throws MojoExecutionException {

        Artifact artifact = new DefaultArtifact(
                WRAPPER_DISTRIBUTION_GROUP_ID,
                WRAPPER_DISTRIBUTION_ARTIFACT_ID,
                distributionType,
                WRAPPER_DISTRIBUTION_EXTENSION,
                wrapperVersion);

        ArtifactRequest request = new ArtifactRequest();
        request.setRepositories(session.getCurrentProject().getRemotePluginRepositories());
        request.setArtifact(artifact);

        try {
            ArtifactResult artifactResult = repositorySystem.resolveArtifact(session.getRepositorySession(), request);
            return artifactResult.getArtifact();

        } catch (ArtifactResolutionException e) {
            throw new MojoExecutionException("artifact: " + artifact + " not resolved.", e);
        }
    }

    private void unpack(Artifact artifact, Path targetFolder) throws MojoExecutionException {
        try (ZipFile zip = new ZipFile(artifact.getFile())) {
            Path root = targetFolder.toRealPath();
            for (ZipEntry entry : Collections.list(zip.entries())) {
                String name = entry.getName();
                if (entry.isDirectory() || !includeDebugScript && name.contains("Debug")) {
                    continue;
                }
                Path target = resolveInside(root, name);
                try (InputStream in = zip.getInputStream(entry)) {
                    Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
                }
                target.toFile().setLastModified(entry.getTime());

                // java.util.zip does not expose the file modes
                PosixFileAttributeView posix = Files.getFileAttributeView(target, PosixFileAttributeView.class);
                if (posix != null) {
                    boolean script = name.equals("mvnw") || name.equals("mvnwDebug");
                    posix.setPermissions(PosixFilePermissions.fromString(script ? "rwxr-xr-x" : "rw-r--r--"));
                }
            }
        } catch (IOException e) {
            throw new MojoExecutionException("Cannot unpack " + artifact + ": " + e.getMessage(), e);
        }
        getLog().info("Unpacked " + buffer().strong(distributionType) + " type wrapper distribution " + artifact);
    }

    /**
     * Resolves the file to write and creates its parent directories. Symbolic links are followed, so that a linked
     * <code>mvnw</code> is updated instead of replaced, but they must not lead out of the project.
     */
    private static Path resolveInside(Path root, String name) throws IOException {
        Path target = root.resolve(name).normalize();
        if (target.startsWith(root)) {
            if (!Files.isDirectory(target.getParent())) {
                Files.createDirectories(target.getParent());
            }
            target = Files.exists(target)
                    ? target.toRealPath()
                    : target.getParent().toRealPath().resolve(target.getFileName());
        }
        if (!target.startsWith(root)) {
            throw new IOException(name + " is outside of the target directory " + root);
        }
        return target;
    }

    /**
     * As long as the content only contains the license and the distributionUrl, we can simply replace it.
     * No need to look for other properties, restore them, respecting comments, etc.
     *
     * @param wrapperVersion the wrapper version
     * @param targetFolder   the folder containing the wrapper.properties
     * @throws MojoExecutionException if writing fails
     */
    private void replaceProperties(String wrapperVersion, Path targetFolder) throws MojoExecutionException {
        String repoUrl = getRepository().getUrl();

        String finalDistributionUrl;
        if (distributionUrl != null && !distributionUrl.trim().isEmpty()) {
            // Use custom distribution URL if provided
            finalDistributionUrl = distributionUrl.trim();
        } else if (mvndVersion != null && !mvndVersion.isEmpty()) {
            // Use Maven Daemon distribution URL
            finalDistributionUrl = "https://archive.apache.org/dist/maven/mvnd/" + mvndVersion + "/maven-mvnd-"
                    + mvndVersion + "-bin.zip";
        } else {
            // Use standard Maven distribution URL
            finalDistributionUrl = repoUrl + "/org/apache/maven/apache-maven/" + mavenVersion + "/apache-maven-"
                    + mavenVersion + "-bin.zip";
        }

        Path wrapperPropertiesFile = targetFolder.resolve("maven-wrapper.properties");

        getLog().info("Configuring .mvn/wrapper/maven-wrapper.properties to use "
                + buffer().strong("Maven " + mavenVersion) + " and download from " + repoUrl);

        try (BufferedWriter out = Files.newBufferedWriter(wrapperPropertiesFile, StandardCharsets.UTF_8)) {
            out.append("wrapperVersion=").append(wrapperVersion).append(System.lineSeparator());
            out.append(DISTRIBUTION_TYPE_PROPERTY_NAME + "=")
                    .append(distributionType)
                    .append(System.lineSeparator());
            out.append("distributionUrl=").append(finalDistributionUrl).append(System.lineSeparator());
            if (distributionSha256Sum != null) {
                out.append("distributionSha256Sum=")
                        .append(distributionSha256Sum)
                        .append(System.lineSeparator());
            }
            if (distributionSha512Sum != null) {
                out.append("distributionSha512Sum=")
                        .append(distributionSha512Sum)
                        .append(System.lineSeparator());
            }
            if (wrapperSha256Sum != null) {
                out.append("wrapperSha256Sum=").append(wrapperSha256Sum).append(System.lineSeparator());
            }
            if (wrapperSha512Sum != null) {
                out.append("wrapperSha512Sum=").append(wrapperSha512Sum).append(System.lineSeparator());
            }
        } catch (IOException ioe) {
            throw new MojoExecutionException("Can't create maven-wrapper.properties", ioe);
        }
    }

    private String getVersion(String defaultVersion, Class<?> clazz, String path) {
        String version = defaultVersion;
        if (version == null || version.trim().isEmpty() || "true".equals(version)) {
            Properties props = new Properties();
            try (InputStream is = clazz.getResourceAsStream("/META-INF/maven/" + path + "/pom.properties")) {
                if (is != null) {
                    props.load(is);
                    version = props.getProperty("version");
                }
            } catch (IOException e) {
                // noop
            }
        }
        return version;
    }

    /**
     * Resolves a version constraint to the highest release it matches in the given repository.
     * A plain version is returned as it is, without looking it up.
     *
     * @see <a href="https://maven.apache.org/pom.html#Dependency_Version_Requirement_Specification">Dependency Version Requirement Specification</a>
     */
    String resolveMavenVersion(String version, RemoteRepository repository) throws MojoExecutionException {
        try {
            VersionConstraint constraint = new GenericVersionScheme().parseVersionConstraint(version);
            if (constraint.getVersion() != null) {
                return version;
            }
        } catch (InvalidVersionSpecificationException e) {
            throw new MojoExecutionException("Invalid Maven version " + version + ": " + e.getMessage(), e);
        }
        Artifact artifact = new DefaultArtifact("org.apache.maven:apache-maven:" + version);
        VersionRangeRequest request =
                new VersionRangeRequest(artifact, Collections.singletonList(repository), "wrapper");
        List<Version> versions;
        try {
            versions = repositorySystem
                    .resolveVersionRange(repositorySystemSession, request)
                    .getVersions();
        } catch (VersionRangeResolutionException e) {
            throw new MojoExecutionException(
                    "Cannot resolve Maven version " + version + " from " + repository.getUrl() + ": " + e.getMessage(),
                    e);
        }
        String resolved = versions.stream()
                .filter(v -> !artifact.setVersion(v.toString()).isSnapshot())
                .max(Comparator.naturalOrder())
                .map(Version::toString)
                .orElseThrow(() -> new MojoExecutionException(
                        "No Maven release matches " + version + " in " + repository.getUrl()));
        getLog().info("Resolved Maven version " + version + " to " + resolved);
        return resolved;
    }

    /**
     * Determine the repository to download Maven from, and to resolve its version constraint in.
     */
    private RemoteRepository getRepository() {
        // adapt to also support MVNW_REPOURL as supported by mvnw scripts from maven-wrapper
        RemoteRepository repository = determineRepository(System.getenv(MVNW_REPOURL));
        getLog().debug("Determined repo URL to use as " + repository.getUrl());
        return repository;
    }

    protected String determineRepoUrl(String envRepoUrl) {
        return determineRepository(envRepoUrl).getUrl();
    }

    RemoteRepository determineRepository(String envRepoUrl) {
        if (envRepoUrl != null && !envRepoUrl.trim().isEmpty() && envRepoUrl.length() > 4) {
            String repoUrl = envRepoUrl.trim();
            if (repoUrl.endsWith("/")) {
                repoUrl = repoUrl.substring(0, repoUrl.length() - 1);
            }
            getLog().debug("Using repo URL from " + MVNW_REPOURL + " environment variable.");
            // no mirror: MVNW_REPOURL is the URL to use, but with the proxy of settings.xml and
            // MVNW_USERNAME/MVNW_PASSWORD, as the wrapper uses them to download from it
            RemoteRepository repository = new RemoteRepository.Builder(DEFAULT_REPO_ID, "default", repoUrl).build();
            RemoteRepository.Builder builder = new RemoteRepository.Builder(repository)
                    .setProxy(repositorySystemSession.getProxySelector().getProxy(repository));
            String username = System.getenv("MVNW_USERNAME");
            if (username != null && !username.isEmpty()) {
                builder.setAuthentication(new AuthenticationBuilder()
                        .addUsername(username)
                        .addPassword(System.getenv("MVNW_PASSWORD"))
                        .build());
            }
            return builder.build();
        }

        // the mirror of central, with its proxy and authentication
        return repositorySystem
                .newResolutionRepositories(
                        repositorySystemSession,
                        Collections.singletonList(
                                new RemoteRepository.Builder(DEFAULT_REPO_ID, "default", DEFAULT_REPO_URL).build()))
                .get(0);
    }
}
