# Usage
<!--
Licensed to the Apache Software Foundation (ASF) under one
or more contributor license agreements.  See the NOTICE file
distributed with this work for additional information
regarding copyright ownership.  The ASF licenses this file
to you under the Apache License, Version 2.0 (the
"License"); you may not use this file except in compliance
with the License.  You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing,
software distributed under the License is distributed on an
"AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
KIND, either express or implied.  See the License for the
specific language governing permissions and limitations
under the License.
-->

Wrapper scripts are a set of files that can be added to your Maven project.
If people want to build this project, they don't need to install Maven first.
Instead they can call the Maven wrapper script (like `mvnw`/`mvnw.cmd`), which will download and unpack Maven into their `${user.home}/.m2/wrapper/dists` folder.
It is also an easy way to let everyone build the project with the same Maven version.

The Apache Maven Wrapper Plugin makes it easier to add these wrapper scripts to your project.

The scripts work like this:
- if the Maven distribution is not in `${user.home}/.m2/wrapper/dists` yet, download and install it
  with a small Java program (proxies, credentials and checksums are handled the same on every OS),
- run the `mvn`/`mvn.cmd` script of the Maven distribution.

Apache Maven Wrapper Distribution Types
-----

Both types install the same `mvnw`/`mvnw.cmd` scripts. They differ only in where the download program
comes from:

- **only-script** _(default)_: the program is embedded in the scripts as Java source and compiled on the
first download, so it needs a JDK (`javac`) then. Only the wrapper scripts are added to the project.

- **bin**: the program comes pre-built as `.mvn/wrapper/maven-wrapper.jar`, so a JRE (`java`) is enough.
The downside is that the project will contain a binary file in the source control management system.

The `script` and `source` types are not supported anymore: `wrapper:wrapper` fails for them and asks to
switch to `only-script` (or `bin`). The `alwaysDownload` and `alwaysUnpack` parameters are ignored.

The type can be specified with `mvn wrapper:wrapper -Dtype={type}`, where `{type}` is any of the types listed above.

When `wrapper:wrapper` is run in a Maven module which contains a `.mvn/wrapper/maven-wrapper.properties` file, then the distribution type of the existing Maven Wrapper is used for the execution of the goal.
This allows updating Maven Wrapper, without unintentionally changing the distribution type for an existing project.
You can still use `-Dtype={type}` to change the distribution type for an existing installation. 

Locking the Wrapper Down
------------------------

After installing or updating the wrapper, record the checksums of what it runs:

```shell
mvn wrapper:wrapper
mvn wrapper:lockdown
```

`wrapper:lockdown` downloads the Maven distribution the way the wrapper does and writes its SHA-256 and SHA-512
checksums (`distributionSha256Sum`, `distributionSha512Sum`) to `.mvn/wrapper/maven-wrapper.properties`. For the
`bin` type it adds those of the committed `maven-wrapper.jar` (`wrapperSha256Sum`, `wrapperSha512Sum`). From then on the wrapper refuses to run anything else.
Run it again after changing the Maven or wrapper version, and from a network you trust: the checksums are only as
good as the files it downloads. mvnd distributions are not locked down, the wrapper does not support their checksums.

The checksums can also be given directly, e.g. `mvn wrapper:wrapper -DdistributionSha512Sum=...`.

Maven Version
-------------
By default the plugin will assume the same version as the Maven runtime (calling `mvn -v`). But you can pick a different version.
You can call `mvn wrapper:wrapper -Dmaven=x`, where `x` is any valid Apache Maven Release (see [Maven Central](https://central.sonatype.com/artifact/org.apache.maven/apache-maven/versions))
or a version constraint (see [Dependency Version Requirement Specification](https://maven.apache.org/pom.html#Dependency_Version_Requirement_Specification)),
such as `-Dmaven="[3.9,4)"` for the latest Maven 3.9.x, or `-Dmaven="[3.6.3,3.8.8],[3.9.11,4)"`.
The plugin then writes the highest release that matches, as found in the repository the wrapper downloads Maven from
(`MVNW_REPOURL`, or your mirror of Maven Central). Quote the value: shells treat brackets, parentheses and commas specially.

Another option is to adjust the `distributionUrl` in `.mvn/wrapper/maven-wrapper.properties` with the specific version.

Debugging
---------

The apache-maven-wrapper distributions all contains the `mvnwDebug`-script for both Windows and Unix based operating systems. 
This makes it possible to debug through Apache Maven, Maven Plugin or Maven Extension. 
You can include these scripts by calling `mvn wrapper:wrapper -DincludeDebug=true`
