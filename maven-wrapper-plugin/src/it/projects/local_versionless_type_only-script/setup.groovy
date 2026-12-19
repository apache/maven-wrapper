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

import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// a versionless distribution, as Maven builds it with -PversionlessMavenDist
Path mavenHome = new File(System.getProperty('maven.home')).toPath()
Path zip = basedir.toPath().resolve('.mvn/wrapper/dist/apache-maven-bin.zip')
Files.createDirectories(zip.parent)
new ZipOutputStream(Files.newOutputStream(zip)).withCloseable { out ->
    Files.walk(mavenHome).filter { Files.isRegularFile(it) }.forEach { file ->
        out.putNextEntry(new ZipEntry('apache-maven/' + mavenHome.relativize(file).toString().replace('\\', '/')))
        Files.copy(file, out)
        out.closeEntry()
    }
}
// relative to .mvn/wrapper
context.get('userProperties').put('distributionUrl', 'dist/apache-maven-bin.zip')
