package main

import (
	"bufio"
	"flag"
	"fmt"
	"io"
	"os"
	"runtime"
	"strings"
	"sync"
)

// Capability is printed by --check and embedded in the binary so apt hooks verify tool compatibility.
const Capability = "t3code-relocate-debs/1"

type stringList []string

func (s *stringList) String() string { return strings.Join(*s, ",") }
func (s *stringList) Set(v string) error {
	*s = append(*s, v)
	return nil
}

func main() {
	os.Exit(run(os.Args[1:], os.Stdin, os.Stdout, os.Stderr))
}

func run(args []string, stdin io.Reader, stdout, stderr io.Writer) int {
	fs := flag.NewFlagSet("relocate-debs", flag.ContinueOnError)
	fs.SetOutput(stderr)
	from := fs.String("from", "com.termux", "the package name the .debs are built for")
	to := fs.String("to", "", "the package name to rewrite them for (same length)")
	var keep stringList
	fs.Var(&keep, "keep", `"from" followed by this stays (Java names inside zips), repeatable`)
	skipExt := fs.String("skip-ext", "apk,jar,zip,aar,whl,dex,jmod", "file extensions left as they are")
	aptMode := fs.Bool("apt", false, "apt's hook: only rewrite .debs in cache/apt/archives")
	jobs := fs.Int("jobs", runtime.NumCPU(), "packages rewritten concurrently")
	check := fs.Bool("check", false, "print "+Capability+" and exit")
	if err := fs.Parse(args); err != nil {
		return 2
	}
	if *check {
		fmt.Fprintln(stdout, Capability)
		return 0
	}
	if len(*to) == 0 || len(*to) != len(*from) {
		fmt.Fprintf(stderr, "relocate-debs: --to must have the length of %q\n", *from)
		return 2
	}
	rw := newRewriter(*from, *to, keep, strings.Split(*skipExt, ","))

	paths := append([]string(nil), fs.Args()...)
	if len(paths) == 0 {
		sc := bufio.NewScanner(stdin)
		sc.Buffer(make([]byte, 64*1024), 1024*1024)
		for sc.Scan() {
			paths = append(paths, sc.Text())
		}
	}
	var debs []string
	for _, p := range paths {
		if !strings.HasSuffix(p, ".deb") {
			continue
		}
		if st, err := os.Stat(p); err != nil || !st.Mode().IsRegular() {
			continue
		}
		if *aptMode && !strings.Contains(p, "/cache/apt/archives/") {
			continue
		}
		debs = append(debs, p)
	}

	if *jobs < 1 {
		*jobs = 1
	}
	work := make(chan string)
	var mu sync.Mutex
	failed := false
	var wg sync.WaitGroup
	for i := 0; i < *jobs; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			for p := range work {
				changed, err := relocateDeb(p, rw)
				mu.Lock()
				if err != nil {
					fmt.Fprintf(stderr, "t3code-relocate-debs: could not adapt %s: %v\n", p, err)
					failed = true
				} else if changed {
					fmt.Fprintf(stdout, "t3code-relocate-debs: adapted %s for %s\n", p[strings.LastIndex(p, "/")+1:], *to)
				}
				mu.Unlock()
			}
		}()
	}
	for _, p := range debs {
		work <- p
	}
	close(work)
	wg.Wait()
	if failed {
		return 1
	}
	return 0
}
