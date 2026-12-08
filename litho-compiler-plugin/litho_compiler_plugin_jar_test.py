# Copyright (c) Meta Platforms, Inc. and affiliates.
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

import importlib.resources
import unittest
import zipfile

MAX_COMPRESSED_BYTES = 2 * 1024 * 1024


class LithoCompilerPluginJarTest(unittest.TestCase):
    def test_plugin_jar_does_not_bundle_kotlin_compiler(self) -> None:
        jar_ref = importlib.resources.files(__package__).joinpath(
            "litho-compiler-plugin.jar"
        )
        with importlib.resources.as_file(jar_ref) as jar_path:
            size = jar_path.stat().st_size
            self.assertLess(
                size,
                MAX_COMPRESSED_BYTES,
                f"litho-compiler-plugin.jar is {size} bytes (> {MAX_COMPRESSED_BYTES}); "
                "ensure kotlin-compiler / kotlin-compiler-embeddable stay in provided_deps only",
            )
            with zipfile.ZipFile(jar_path) as zf:
                bundled_kotlin = [
                    n for n in zf.namelist() if n.startswith("org/jetbrains/kotlin/")
                ]
                self.assertEqual(
                    [],
                    bundled_kotlin[:5],
                    "litho-compiler-plugin.jar bundles org/jetbrains/kotlin/* classes; "
                    "keep compiler jars in provided_deps, not deps",
                )
