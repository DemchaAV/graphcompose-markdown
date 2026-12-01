# Builds the DOCX files the tests use, so no binary file is committed.

Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

$script:utf8 = New-Object Text.UTF8Encoding($false)
$script:relationships = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships'

function Read-Parts([string]$Path) {
    $parts = [ordered]@{}
    $zip = [IO.Compression.ZipFile]::OpenRead($Path)
    try {
        foreach ($entry in $zip.Entries) {
            $buffer = New-Object IO.MemoryStream
            $content = $entry.Open()
            try { $content.CopyTo($buffer) } finally { $content.Dispose() }
            $parts[$entry.FullName] = $buffer.ToArray()
        }
    } finally {
        $zip.Dispose()
    }
    $parts
}

function Write-Parts($Parts, [string]$Path) {
    $zip = [IO.Compression.ZipFile]::Open($Path, 'Create')
    try {
        foreach ($name in $Parts.Keys) {
            $content = $zip.CreateEntry($name).Open()
            try { $content.Write($Parts[$name], 0, $Parts[$name].Length) } finally { $content.Dispose() }
        }
    } finally {
        $zip.Dispose()
    }
}

# A small valid document: two pages, a style part, one image and one hyperlink.
function New-TestDocx([string]$Path) {
    $png = [Convert]::FromBase64String(
        'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==')
    $drawing = '<w:drawing><wp:inline><wp:extent cx="360000" cy="360000"/><wp:docPr id="1" name="Image"/>' +
        '<a:graphic xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">' +
        '<a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture">' +
        '<pic:pic xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture">' +
        '<pic:nvPicPr><pic:cNvPr id="1" name="Image"/><pic:cNvPicPr/></pic:nvPicPr>' +
        '<pic:blipFill><a:blip r:embed="rId2"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>' +
        '<pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="360000" cy="360000"/></a:xfrm>' +
        '<a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic>' +
        '</wp:inline></w:drawing>'
    $text = [ordered]@{
        '[Content_Types].xml'          = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
            '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' +
            '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>' +
            '<Default Extension="png" ContentType="image/png"/>' +
            '<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>' +
            '<Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>' +
            '</Types>'
        '_rels/.rels'                  = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
            '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' +
            "<Relationship Id=`"rId1`" Type=`"$relationships/officeDocument`" Target=`"word/document.xml`"/></Relationships>"
        'word/document.xml'            = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
            '<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"' +
            " xmlns:r=`"$relationships`"" +
            ' xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"><w:body>' +
            "<w:p><w:r><w:t>First page</w:t></w:r><w:r>$drawing</w:r></w:p>" +
            '<w:p><w:r><w:br w:type="page"/><w:t>Second page</w:t></w:r>' +
            '<w:hyperlink r:id="rId3"><w:r><w:t>link</w:t></w:r></w:hyperlink></w:p>' +
            '<w:sectPr><w:pgSz w:w="11906" w:h="16838"/></w:sectPr></w:body></w:document>'
        'word/_rels/document.xml.rels' = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
            '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' +
            "<Relationship Id=`"rId1`" Type=`"$relationships/styles`" Target=`"styles.xml`"/>" +
            "<Relationship Id=`"rId2`" Type=`"$relationships/image`" Target=`"media/image1.png`"/>" +
            "<Relationship Id=`"rId3`" Type=`"$relationships/hyperlink`" Target=`"https://example.com/`" TargetMode=`"External`"/></Relationships>"
        'word/styles.xml'              = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
            '<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"/>'
    }
    $parts = [ordered]@{}
    foreach ($name in $text.Keys) { $parts[$name] = $utf8.GetBytes($text[$name]) }
    $parts['word/media/image1.png'] = $png
    Write-Parts $parts $Path
}

$damageKinds = @(
    'truncated-zip', 'malformed-xml', 'missing-document', 'missing-relationships',
    'missing-image-relationship', 'missing-hyperlink-relationship', 'missing-image',
    'missing-styles', 'missing-content-types', 'invalid-structure'
)

# Removes the document's relationships of one type but keeps the references to them.
function Remove-Relationship($Parts, [string]$Type) {
    $name = 'word/_rels/document.xml.rels'
    $text = $utf8.GetString($Parts[$name])
    $cut = [regex]::Replace($text, "<Relationship [^>]*Type=`"[^`"]*/$Type`"[^>]*/>", '')
    if ($cut -eq $text) { throw "no relationship of type $Type" }
    $Parts[$name] = $utf8.GetBytes($cut)
}

# Copies a DOCX and damages the copy in one way.
function New-DamagedDocx([string]$Source, [string]$Path, [string]$Kind) {
    if ($Kind -eq 'truncated-zip') {
        $bytes = [IO.File]::ReadAllBytes($Source)
        [IO.File]::WriteAllBytes($Path, [byte[]]$bytes[0..([int]($bytes.Length * 0.6))])
        return
    }
    $parts = Read-Parts $Source
    $document = $utf8.GetString($parts['word/document.xml'])
    switch ($Kind) {
        'malformed-xml' {
            $parts['word/document.xml'] = $utf8.GetBytes($document.Substring(0, [int]($document.Length / 2)))
        }
        'missing-document' { $parts.Remove('word/document.xml') }
        'missing-relationships' { $parts.Remove('word/_rels/document.xml.rels') }
        'missing-image-relationship' { Remove-Relationship $parts 'image' }
        'missing-hyperlink-relationship' { Remove-Relationship $parts 'hyperlink' }
        'missing-image' { $parts.Remove('word/media/image1.png') }
        'missing-styles' { $parts.Remove('word/styles.xml') }
        'missing-content-types' { $parts.Remove('[Content_Types].xml') }
        'invalid-structure' {
            # Well-formed XML, but a table row cannot stand directly in the body.
            $parts['word/document.xml'] = $utf8.GetBytes($document.Replace('<w:body>', '<w:body><w:tr><w:p/></w:tr>'))
        }
        default { throw "unknown kind of damage: $Kind" }
    }
    Write-Parts $parts $Path
}
