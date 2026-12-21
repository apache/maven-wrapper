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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.apache.maven.plugin.MojoExecutionException;
import org.eclipse.aether.RepositorySystem;
import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.repository.Proxy;
import org.eclipse.aether.repository.ProxySelector;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.resolution.VersionRangeRequest;
import org.eclipse.aether.resolution.VersionRangeResolutionException;
import org.eclipse.aether.resolution.VersionRangeResult;
import org.eclipse.aether.util.repository.DefaultProxySelector;
import org.eclipse.aether.util.version.GenericVersionScheme;
import org.eclipse.aether.version.InvalidVersionSpecificationException;
import org.eclipse.aether.version.Version;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WrapperMojoTest {
    @Mock(strictness = Mock.Strictness.LENIENT)
    private RepositorySystem repositorySystem;

    @Mock
    private RepositorySystemSession repositorySystemSession;

    @Captor
    private ArgumentCaptor<VersionRangeRequest> requestCaptor;

    @InjectMocks
    private WrapperMojo wrapperMojo;

    @BeforeEach
    void setupMocks() {
        when(repositorySystem.newResolutionRepositories(same(repositorySystemSession), anyList()))
                .then(i -> i.getArguments()[1]);
        lenient().when(repositorySystemSession.getProxySelector()).thenReturn(proxySelector);
    }

    private final Proxy proxy = new Proxy(Proxy.TYPE_HTTP, "proxy.example", 3128);

    private final ProxySelector proxySelector = new DefaultProxySelector().add(proxy, "localhost");

    @Test
    void userSuppliedRepoUsesSettingsProxy() {
        RemoteRepository repository = wrapperMojo.determineRepository("https://repo.example/maven2");

        assertEquals("https://repo.example/maven2", repository.getUrl());
        assertEquals(proxy, repository.getProxy());
        assertNull(wrapperMojo.determineRepository("http://localhost/maven2").getProxy());
    }

    private final RemoteRepository repository =
            new RemoteRepository.Builder("central", "default", "https://repo.example/maven2").build();

    @Test
    void resolveMavenVersionPlainVersionIsNotLookedUp() throws MojoExecutionException {
        assertEquals("3.9.9", wrapperMojo.resolveMavenVersion("3.9.9", repository));
        assertEquals("4.0.0-rc-2", wrapperMojo.resolveMavenVersion("4.0.0-rc-2", repository));

        verifyNoInteractions(repositorySystem);
    }

    @Test
    void resolveMavenVersionHighestRelease() throws Exception {
        String constraint = "[3.6.3,3.8.8],[3.9.11,4)";
        when(repositorySystem.resolveVersionRange(eq(repositorySystemSession), requestCaptor.capture()))
                .thenReturn(rangeResult("3.6.3", "3.9.11", "3.9.12", "3.9.13-SNAPSHOT", "3.8.8"));

        assertEquals("3.9.12", wrapperMojo.resolveMavenVersion(constraint, repository));

        VersionRangeRequest request = requestCaptor.getValue();
        assertEquals(Collections.singletonList(repository), request.getRepositories());
        assertEquals("wrapper", request.getRequestContext());
        Artifact artifact = request.getArtifact();
        assertEquals("org.apache.maven", artifact.getGroupId());
        assertEquals("apache-maven", artifact.getArtifactId());
        assertEquals(constraint, artifact.getVersion());
    }

    @Test
    void resolveMavenVersionNoReleaseFails() throws Exception {
        when(repositorySystem.resolveVersionRange(eq(repositorySystemSession), requestCaptor.capture()))
                .thenReturn(rangeResult("3.9.13-SNAPSHOT"));

        assertThrows(MojoExecutionException.class, () -> wrapperMojo.resolveMavenVersion("[3.9,4)", repository));
    }

    @Test
    void resolveMavenVersionResolutionErrorFails() throws Exception {
        when(repositorySystem.resolveVersionRange(eq(repositorySystemSession), requestCaptor.capture()))
                .thenThrow(VersionRangeResolutionException.class);

        assertThrows(MojoExecutionException.class, () -> wrapperMojo.resolveMavenVersion("[3.9,4)", repository));
    }

    @Test
    void resolveMavenVersionInvalidConstraintFails() {
        assertThrows(MojoExecutionException.class, () -> wrapperMojo.resolveMavenVersion("[3.9,4", repository));
    }

    private static VersionRangeResult rangeResult(String... versions) throws InvalidVersionSpecificationException {
        List<Version> list = new ArrayList<>();
        for (String version : versions) {
            list.add(new GenericVersionScheme().parseVersion(version));
        }
        return new VersionRangeResult(new VersionRangeRequest()).setVersions(list);
    }

    @Test
    void userSuppliedRepoUrlGetsTrailingSlashTrimmed() {
        // when
        String determinedRepoUrl = wrapperMojo.determineRepoUrl(WrapperMojo.DEFAULT_REPO_URL + "/");

        // then
        assertEquals(WrapperMojo.DEFAULT_REPO_URL, determinedRepoUrl);
    }

    @Test
    void nullRepoUrlNotUsed() {
        // when
        String determinedRepoUrl = wrapperMojo.determineRepoUrl(null);

        // then
        assertEquals(WrapperMojo.DEFAULT_REPO_URL, determinedRepoUrl);
    }

    @Test
    void emptyRepoUrlNotUsed() {
        // when
        String determinedRepoUrl = wrapperMojo.determineRepoUrl("");

        // then
        assertEquals(WrapperMojo.DEFAULT_REPO_URL, determinedRepoUrl);
    }

    @Test
    void slashRepoUrlNotUsed() {
        // when
        String determinedRepoUrl = wrapperMojo.determineRepoUrl("/");

        // then
        assertEquals(WrapperMojo.DEFAULT_REPO_URL, determinedRepoUrl);
    }
}
