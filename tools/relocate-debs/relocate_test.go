package main

import (
	"archive/tar"
	"bytes"
	"compress/gzip"
	"crypto/md5"
	"encoding/hex"
	"io"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/klauspost/compress/zstd"
	"github.com/ulikunitz/xz"
)

func md5sum(b []byte) string {
	s := md5.Sum(b)
	return hex.EncodeToString(s[:])
}

func buildTestTar(t *testing.T, script string) []byte {
	t.Helper()
	var b bytes.Buffer
	tw := tar.NewWriter(&b)
	entries := []struct {
		name    string
		typ     byte
		mode    int64
		content string
		link    string
	}{
		{name: "./", typ: tar.TypeDir, mode: 0755},
		{name: "./data/data/com.termux/files/usr/bin/am", typ: tar.TypeReg, mode: 0755, content: script},
		{name: "./data/data/com.termux/files/usr/bin/sh", typ: tar.TypeSymlink, mode: 0777, link: "/data/data/com.termux/files/usr/bin/dash"},
	}
	for _, e := range entries {
		h := &tar.Header{
			Name:     e.name,
			Typeflag: e.typ,
			Mode:     e.mode,
			Size:     int64(len(e.content)),
			Linkname: e.link,
		}
		if err := tw.WriteHeader(h); err != nil {
			t.Fatal(err)
		}
		if len(e.content) > 0 {
			io.WriteString(tw, e.content)
		}
	}
	tw.Close()
	return b.Bytes()
}

func buildControlTar(t *testing.T, amContent string) []byte {
	t.Helper()
	var b bytes.Buffer
	tw := tar.NewWriter(&b)
	files := map[string]string{
		"./control":  "Package: sample\nVersion: 1.0.0\n",
		"./md5sums":  md5sum([]byte(amContent)) + "  data/data/com.termux/files/usr/bin/am\n",
		"./postinst": "#!/data/data/com.termux/files/usr/bin/sh\necho /data/data/com.termux/files/usr\n",
	}
	for name, content := range files {
		if err := tw.WriteHeader(&tar.Header{Name: name, Typeflag: tar.TypeReg, Mode: 0644, Size: int64(len(content))}); err != nil {
			t.Fatal(err)
		}
		io.WriteString(tw, content)
	}
	tw.Close()
	return b.Bytes()
}

func writeDebFixture(t *testing.T, path, codec string, controlRaw, dataRaw []byte) {
	t.Helper()
	compress := func(in []byte) []byte {
		var out bytes.Buffer
		switch codec {
		case "gz":
			w := gzip.NewWriter(&out)
			w.Write(in)
			w.Close()
		case "xz":
			w, err := xz.NewWriter(&out)
			if err != nil {
				t.Fatal(err)
			}
			w.Write(in)
			w.Close()
		case "zst":
			w, err := zstd.NewWriter(&out)
			if err != nil {
				t.Fatal(err)
			}
			w.Write(in)
			w.Close()
		default:
			t.Fatalf("unknown codec %s", codec)
		}
		return out.Bytes()
	}

	var deb bytes.Buffer
	deb.WriteString(arMagic)
	writeArMember(&deb, "debian-binary", 4, strings.NewReader("2.0\n"))
	ctrl := compress(controlRaw)
	data := compress(dataRaw)
	writeArMember(&deb, "control.tar."+codec, int64(len(ctrl)), bytes.NewReader(ctrl))
	writeArMember(&deb, "data.tar."+codec, int64(len(data)), bytes.NewReader(data))
	if err := os.WriteFile(path, deb.Bytes(), 0644); err != nil {
		t.Fatal(err)
	}
}

func TestRelocateDebAllCodecs(t *testing.T) {
	amContent := "#!/data/data/com.termux/files/usr/bin/sh\nexec app_process / com.termux.termuxam.Am \"$@\"\n"
	rw := newRewriter("com.termux", "com.t3code", []string{".termuxam"}, []string{"apk", "jar", "zip"})
	for _, codec := range []string{"gz", "xz", "zst"} {
		t.Run(codec, func(t *testing.T) {
			dir := t.TempDir()
			debPath := filepath.Join(dir, "sample_"+codec+".deb")
			writeDebFixture(t, debPath, codec, buildControlTar(t, amContent), buildTestTar(t, amContent))

			changed, err := relocateDeb(debPath, rw)
			if err != nil || !changed {
				t.Fatalf("codec %s failed: changed=%v err=%v", codec, changed, err)
			}

			f, err := os.Open(debPath)
			if err != nil {
				t.Fatal(err)
			}
			defer f.Close()
			members, err := readAr(f)
			if err != nil {
				t.Fatal(err)
			}
			if len(members) != 3 || members[1].name != "control.tar.gz" || members[2].name != "data.tar.gz" {
				t.Fatalf("unexpected members: %+v", members)
			}

			readEntries := func(m arMember) map[string]string {
				gz, err := gzip.NewReader(io.NewSectionReader(f, m.offset, m.size))
				if err != nil {
					t.Fatal(err)
				}
				defer gz.Close()
				tr := tar.NewReader(gz)
				out := map[string]string{}
				for {
					h, err := tr.Next()
					if err == io.EOF {
						break
					}
					if err != nil {
						t.Fatal(err)
					}
					if h.Typeflag == tar.TypeSymlink {
						out[h.Name] = "LINK:" + h.Linkname
					} else {
						b, _ := io.ReadAll(tr)
						out[h.Name] = string(b)
					}
				}
				return out
			}

			dataEntries := readEntries(members[2])
			gotAm := dataEntries["./data/data/com.t3code/files/usr/bin/am"]
			wantAm := "#!/data/data/com.t3code/files/usr/bin/sh\nexec app_process / com.termux.termuxam.Am \"$@\"\n"
			if gotAm != wantAm {
				t.Fatalf("am mismatch: got %q want %q", gotAm, wantAm)
			}
			if link := dataEntries["./data/data/com.t3code/files/usr/bin/sh"]; link != "LINK:/data/data/com.t3code/files/usr/bin/dash" {
				t.Fatalf("symlink mismatch: %q", link)
			}
			ctrlEntries := readEntries(members[1])
			wantSum := md5sum([]byte(wantAm)) + "  data/data/com.t3code/files/usr/bin/am\n"
			if ctrlEntries["./md5sums"] != wantSum {
				t.Fatalf("md5sums mismatch: got %q want %q", ctrlEntries["./md5sums"], wantSum)
			}
		})
	}
}

func TestCheckAndAptFlags(t *testing.T) {
	var out, errBuf bytes.Buffer
	if code := run([]string{"--check"}, strings.NewReader(""), &out, &errBuf); code != 0 || strings.TrimSpace(out.String()) != Capability {
		t.Fatalf("--check failed: code=%d out=%q err=%q", code, out.String(), errBuf.String())
	}
	out.Reset()
	errBuf.Reset()
	if code := run([]string{"--to", "too-short"}, strings.NewReader(""), &out, &errBuf); code != 2 {
		t.Fatalf("expected exit 2 on invalid length, got %d", code)
	}
}
