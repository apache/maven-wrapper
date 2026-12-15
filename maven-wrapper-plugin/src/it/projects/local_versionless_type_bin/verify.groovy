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
assert log.contains('Apache Maven ')
// installed from the local file below the wrapper's own dists
def dists = new File(basedir, 'target/m2/wrapper/dists')
assert dists.listFiles().size() == 1
def homes = []
dists.eachFileRecurse { if (it.name == 'mvn' && it.parentFile.name == 'bin') homes << it.parentFile.parentFile }
assert homes.size() == 1 : homes
// the version-less zip name gives the dists directory name
assert dists.listFiles()[0].name.startsWith('apache-maven')
