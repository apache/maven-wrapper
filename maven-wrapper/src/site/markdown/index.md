---
title: Introduction
author: 
  - Hervé Boutemy
date: 2021-04-05
---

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

# Maven Wrapper Jar

Maven Wrapper Jar holds a single class, `org.apache.maven.wrapper.DistributionInstaller`: it downloads a Maven
distribution and installs it under `~/.m2/wrapper/dists`, handling proxies, credentials and checksums.

The [`mvnw`/`mvnw.cmd` scripts](../maven-wrapper-distribution/) run it the first time a Maven version is needed,
then run the `mvn`/`mvn.cmd` scripts of the installed distribution. With `bin`, the scripts run the installer
from `.mvn/wrapper/maven-wrapper.jar`. With `only-script`, they use `javac` to compile
`.mvn/wrapper/DistributionInstaller.java` before running it.
