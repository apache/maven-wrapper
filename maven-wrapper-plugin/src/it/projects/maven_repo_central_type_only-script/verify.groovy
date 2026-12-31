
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

Properties props = new Properties()
new File(basedir, '.mvn/wrapper/maven-wrapper.properties').withInputStream { props.load(it) }
log = new File(basedir, 'build.log').text

// the project still points to Maven Central...
assert props.distributionUrl.startsWith('https://repo.maven.apache.org/maven2/')
// ...but mvnw downloads from MAVEN_REPO_CENTRAL
assert log.contains('Downloading ' + mrmRepositoryUrl + '/org/apache/maven/apache-maven/3.9.9/apache-maven-3.9.9-bin.zip to ')
assert log.contains('Apache Maven 3.9.9')
// ...without printing the password
assert !log.contains('SECRET')
