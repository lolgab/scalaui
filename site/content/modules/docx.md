---
title: docx
section: Modules
order: 20
description: Read and write the zip and XML Open Packaging Convention container behind .docx files.
---
# docx

`scalaui.docx` reads and writes the package container behind `.docx`, `.xlsx` and `.pptx` files: a zip archive of XML and binary parts. It has no document model, styles or layout; you work with the parts directly. Depends on [geom](geom.md), [deflate](deflate.md) and xmlstub, plus `scala-xml` 2.4.0 and `jsoniter-scala-core`.

```scala
import scalaui.docx.Package
```

## API

```scala
final class Package(val parts: mutable.LinkedHashMap[String, Array[Byte]]):
  def xml(name: String): Option[scala.xml.Elem]   // parse a part as XML
  def toBytes: Array[Byte]                         // write the archive

object Package:
  def read(bytes: Array[Byte]): Package            // read a .docx, .xlsx or .pptx archive
```

`parts` maps part names (such as `word/document.xml`) to their bytes, in archive order. It is mutable: replace or add parts, then call `toBytes`.

## Limits

- XML is parsed with scala-xml's `ConstructingParser`, because the SAX loader (`XML.load`) does not exist on Scala Native. External entities are refused: the xmlstub module's `java.net.URL` throws from `openStream`.
- The zip reader and writer are in `Package`, on top of [deflate](deflate.md): stored and deflate methods, UTF-8 names, CRC-32 checked on read. No Zip64 (archives over 4 GB or 65,535 entries) and no encryption.
- Legacy binary `.doc` files (OLE compound files) are not supported.

## Example

```scala
import scalaui.docx.Package
import java.nio.file.{Files, Paths}

@main def docxText(): Unit =
  val pkg = Package.read(Files.readAllBytes(Paths.get("letter.docx")))
  println(pkg.parts.keys.mkString("\n"))

  val doc = pkg.xml("word/document.xml").get
  println((doc \\ "t").map(_.text).mkString)   // the text runs, concatenated

  pkg.parts("docProps/app.xml") = "<Properties/>".getBytes("UTF-8")
  Files.write(Paths.get("out.docx"), pkg.toBytes)
```
