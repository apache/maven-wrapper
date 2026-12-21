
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

// lockdown recorded the checksums of the committed jar and of the distribution...
def sha = { String algorithm, File file -> java.security.MessageDigest.getInstance(algorithm).digest(file.bytes).encodeHex().toString() }
assert props.wrapperSha256Sum == sha('SHA-256', new File(basedir, '.mvn/wrapper/maven-wrapper.jar'))
assert props.wrapperSha512Sum == sha('SHA-512', new File(basedir, '.mvn/wrapper/maven-wrapper.jar'))
assert props.distributionSha256Sum ==~ /[0-9a-f]{64}/
assert props.distributionSha512Sum ==~ /[0-9a-f]{128}/
assert log.contains('[INFO] Locked distributionSha512Sum=')
// ...and the wrapper still runs with them
assert log.contains('Apache Maven ')
