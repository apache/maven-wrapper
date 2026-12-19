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

log = new File(basedir, 'build.log').text
assert log.contains('Resolved apache-maven-4.9.999-SNAPSHOT-bin.zip to apache-maven-4.9.999-20250710.120440-1-bin.zip')
assert log.contains('Apache Maven 4.9.999 from SNAPSHOT distribution')

// a moving snapshot cannot be locked down
assert log.contains('always means the latest snapshot')
Properties props = new Properties()
new File(basedir, '.mvn/wrapper/maven-wrapper.properties').withInputStream { props.load(it) }
assert props.distributionUrl.endsWith('/apache-maven-4.9.999-SNAPSHOT-bin.zip')
assert !props.containsKey('distributionSha256Sum')
assert !props.containsKey('distributionSha512Sum')
