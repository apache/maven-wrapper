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

import com.sun.net.httpserver.HttpServer

import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// a distribution only served with Basic authentication, as a private repository manager does
Path mavenHome = new File(System.getProperty('maven.home')).toPath()
ByteArrayOutputStream zip = new ByteArrayOutputStream()
new ZipOutputStream(zip).withCloseable { out ->
    Files.walk(mavenHome).filter { Files.isRegularFile(it) }.forEach { file ->
        out.putNextEntry(new ZipEntry('maven/' + mavenHome.relativize(file).toString().replace('\\', '/')))
        Files.copy(file, out)
        out.closeEntry()
    }
}
byte[] body = zip.toByteArray()
// the password is quoted in the netrc file, as it holds a space
String expected = 'Basic ' + Base64.encoder.encodeToString('alice:open sesame'.getBytes('UTF-8'))
List<String> seen = Collections.synchronizedList([])

HttpServer server = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
server.createContext('/maven.zip') { exchange ->
    String auth = exchange.requestHeaders.getFirst('Authorization')
    seen << String.valueOf(auth)
    if (auth == expected) {
        exchange.sendResponseHeaders(200, body.length)
        exchange.responseBody.withCloseable { it.write(body) }
    } else {
        exchange.responseHeaders.add('WWW-Authenticate', 'Basic realm="it"')
        exchange.sendResponseHeaders(401, -1)
        exchange.close()
    }
}
server.start()
// verify.groovy runs in this JVM too: hand it the server to check and stop
System.properties.put('netrc_type_bin.server', server)
System.properties.put('netrc_type_bin.seen', seen)

new File(basedir, 'netrc').text = """\
# credentials of another host must not be used
machine example.invalid login bob password wrong
machine 127.0.0.1
  login alice
  password "open sesame"
"""
context.get('userProperties').put('distributionUrl', "http://127.0.0.1:${server.address.port}/maven.zip".toString())
