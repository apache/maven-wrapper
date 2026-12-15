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

import java.nio.file.Path;
import java.nio.file.Paths;

import org.apache.maven.plugin.MojoExecutionException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class LockdownMojoTest {
    private final Path propertiesFile = Paths.get("project/.mvn/wrapper/maven-wrapper.properties");

    @Test
    void relativeDistributionUrlIsAFileBelowTheWrapperDirectory() throws Exception {
        assertEquals(
                Paths.get("project/.mvn/wrapper/dist/apache-maven-3.9.9-bin.zip")
                        .toAbsolutePath()
                        .toUri(),
                LockdownMojo.distributionUrl(propertiesFile, "dist/apache-maven-3.9.9-bin.zip", "https://ignored"));
    }

    @Test
    void mvnwRepoUrlReplacesWhatComesBeforeTheMavenPackage() throws Exception {
        String url = "https://server/whatever/org/apache/maven/apache-maven/3.9.9/apache-maven-3.9.9-bin.zip";
        assertEquals(
                "https://repo/test/org/apache/maven/apache-maven/3.9.9/apache-maven-3.9.9-bin.zip",
                LockdownMojo.distributionUrl(propertiesFile, url, "https://repo/test")
                        .toString());
        assertEquals(
                "https://repo/test/org/apache/maven/apache-maven/3.9.9/apache-maven-3.9.9-bin.zip",
                LockdownMojo.distributionUrl(propertiesFile, url, "https://repo/test/")
                        .toString());
        assertEquals(
                url, LockdownMojo.distributionUrl(propertiesFile, url, null).toString());
        // like mvnw, a URL of another layout is used as it is
        assertEquals(
                "https://server/maven.zip",
                LockdownMojo.distributionUrl(propertiesFile, "https://server/maven.zip", "https://repo/test")
                        .toString());
    }

    @Test
    void missingDistributionUrlFails() {
        assertThrows(MojoExecutionException.class, () -> LockdownMojo.distributionUrl(propertiesFile, " ", null));
    }
}
